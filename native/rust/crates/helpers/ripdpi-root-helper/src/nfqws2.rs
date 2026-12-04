//! Foreground nfqws2 and firewall state owned by the helper main loop.

use std::fs;
use std::io;
use std::os::unix::fs::{FileTypeExt, MetadataExt};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use nix::sys::signal::{Signal, kill};
use nix::unistd::Pid;
use ripdpi_root_helper_protocol::{Nfqws2Status, StartNfqws2Params};

mod pidfile;
mod stale;
mod trusted_assets;

use pidfile::PidFile;

const QUEUE: u16 = 49379;
const BYPASS_MARK: &str = "0x40000000/0x40000000";
const CONNECTION_MARK: &str = "0x20000000/0x20000000";
const READY_TIMEOUT: Duration = Duration::from_secs(5);
const STOP_TIMEOUT: Duration = Duration::from_millis(500);
const FIREWALL_START_TIMEOUT: Duration = Duration::from_secs(3);
const FIREWALL_STOP_TIMEOUT: Duration = Duration::from_secs(1);
const CLEANUP_RETRY_MIN: Duration = Duration::from_millis(200);
const CLEANUP_RETRY_MAX: Duration = Duration::from_secs(5);

#[derive(Debug, Clone, PartialEq, Eq)]
struct ValidatedStart {
    binary: PathBuf,
    directory: PathBuf,
    args: Vec<String>,
    owner_pid: u32,
    owner_start: String,
    protect_path: Option<PathBuf>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct FirewallCommand {
    program: PathBuf,
    args: Vec<String>,
}

struct ActiveBackend {
    config: ValidatedStart,
    child: Option<Child>,
    pidfile: PidFile,
    undo: Vec<FirewallCommand>,
}

pub(crate) struct Nfqws2Backend {
    files_dir: PathBuf,
    files_directory: fs::File,
    uid: u32,
    active: Option<ActiveBackend>,
    last_error: Option<String>,
    shutdown_requested: bool,
    cleanup_backoff: Duration,
    cleanup_retry_at: Option<Instant>,
    stale_cleanup: Option<stale::Cleanup>,
}

impl Nfqws2Backend {
    pub(crate) fn new(files_dir: &Path) -> io::Result<Self> {
        let files_dir = fs::canonicalize(files_dir)?;
        let files_directory = pidfile::open_directory(&files_dir)?;
        let metadata = files_directory.metadata()?;
        if metadata.uid() == 0 || metadata.mode() & 0o002 != 0 {
            return Err(invalid("nfqws2 needs a private non-root app directory"));
        }
        Ok(Self {
            files_dir,
            files_directory,
            uid: metadata.uid(),
            active: None,
            last_error: None,
            shutdown_requested: false,
            cleanup_backoff: Duration::ZERO,
            cleanup_retry_at: None,
            stale_cleanup: None,
        })
    }

    pub(crate) fn start(&mut self, params: StartNfqws2Params) -> Nfqws2Status {
        self.poll();
        if self.shutdown_requested {
            let mut status = self.status();
            status.capability_error = Some("root helper shutdown is pending".to_owned());
            return status;
        }
        if self.stale_cleanup.is_some() {
            return self.status();
        }
        let (config, working_directory) = match self.validate(params) {
            Ok(validated) => validated,
            Err(error) => {
                let mut status = self.status();
                status.capability_error = Some(error.to_string());
                return status;
            }
        };
        if self.active.as_ref().is_some_and(|active| active.child.is_some() && active.config == config) {
            return self.status();
        }
        let prepared = trusted_assets::TrustedAssets::shipped().and_then(|assets| {
            let args = assets.prepare_args(&config.args, &config.directory)?;
            Ok((assets.executable(&config.binary, &self.files_dir, 0)?, args))
        });
        let (executable, args) = match prepared {
            Ok(prepared) => prepared,
            Err(error) => {
                let mut status = self.status();
                status.capability_error = Some(error.to_string());
                return status;
            }
        };
        self.stop();
        if self.active.is_some() {
            return self.status();
        }
        self.begin_stale_cleanup(stale::Cleanup::discover());
        if self.stale_cleanup.is_some() {
            return self.status();
        }
        self.last_error = None;
        let pidfile = PidFile { directory: working_directory, name: format!(".nfqws2-{}.pid", std::process::id()) };
        let result = (|| {
            pidfile.remove()?;
            let mut command = executable.command();
            let mut chdir = std::ffi::OsString::from("--chdir=");
            chdir.push(&config.directory);
            let mut pidfile_arg = std::ffi::OsString::from("--pidfile=");
            pidfile_arg.push(config.directory.join(&pidfile.name));
            command.current_dir("/").arg(format!("--uid={}", self.uid)).arg(chdir).args(args).arg(pidfile_arg).args([
                format!("--qnum={QUEUE}"),
                "--fwmark=0x40000000".to_owned(),
                "--intercept=1".to_owned(),
                "--debug=0".to_owned(),
            ]);
            command.env_clear().env("RIPDPI_NFQWS2_MANAGED", "1");
            if let Some(path) = &config.protect_path {
                command.env("RIPDPI_PROTECT_PATH", path);
            }
            let child = command.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).spawn()?;
            self.active = Some(ActiveBackend { config, child: Some(child), pidfile, undo: Vec::new() });
            let Some(active) = self.active.as_mut() else {
                return Err(io::Error::other("nfqws2 state was not installed"));
            };
            await_ready(active, self.uid)?;
            let commands = firewall_commands(self.uid, std::process::id())?;
            let deadline = Instant::now() + FIREWALL_START_TIMEOUT;
            for program in [firewall_program("iptables")?, firewall_program("ip6tables")?] {
                stale::remove_own_chains(&program, self.uid, std::process::id(), deadline)?;
            }
            install_rules(&commands, &mut active.undo, &mut |command| run_firewall(command, deadline))
        })();
        if let Err(error) = result {
            self.stop();
            if self.last_error.is_none() {
                self.last_error = Some(format!("nfqws2 activation failed: {error}"));
            }
        }
        self.status()
    }

    pub(crate) fn stop(&mut self) -> Nfqws2Status {
        self.last_error = None;
        if let Some(cleanup) = self.stale_cleanup.as_mut() {
            match cleanup.run(&self.files_dir, self.uid, firewall_programs) {
                Ok(()) => self.stale_cleanup = None,
                Err(error) => self.last_error = Some(format!("nfqws2 stale cleanup failed: {error}")),
            }
        }
        let Some(mut active) = self.active.take() else {
            return self.status();
        };
        let deadline = Instant::now() + FIREWALL_STOP_TIMEOUT;
        if let Err(error) = undo_rules(&mut active.undo, &mut |command| run_firewall(command, deadline)) {
            self.last_error = Some(format!("nfqws2 firewall cleanup failed: {error}"));
        }
        if let Some(mut child) = active.child.take()
            && let Err(error) = terminate_child(&mut child)
        {
            self.last_error = Some(format!("nfqws2 child cleanup failed: {error}"));
            active.child = Some(child);
        }
        let pidfile_cleanup_pending = match active.pidfile.remove() {
            Ok(()) => false,
            Err(error) => {
                self.last_error = Some(format!("nfqws2 pidfile cleanup failed: {error}"));
                true
            }
        };
        if pidfile_cleanup_pending || !active.undo.is_empty() || active.child.is_some() {
            self.active = Some(active);
        }
        self.status()
    }

    pub(crate) fn poll(&mut self) {
        if self.shutdown_requested
            || self.stale_cleanup.is_some()
            || (self.active.is_some() && self.last_error.is_some())
        {
            self.retry_cleanup();
            return;
        }
        let Some(active) = self.active.as_mut() else { return };
        let reason = match active.child.as_mut() {
            Some(child) => match child.try_wait() {
                Ok(Some(status)) => Some(format!("nfqws2 exited: {status}")),
                Err(error) => Some(format!("nfqws2 process status failed: {error}")),
                Ok(None) => match owner_identity(active.config.owner_pid, self.uid) {
                    Ok(start) if start == active.config.owner_start => None,
                    _ => Some("nfqws2 app owner exited".to_owned()),
                },
            },
            None => Some("nfqws2 firewall cleanup is pending".to_owned()),
        };
        if let Some(reason) = reason {
            self.stop();
            if self.last_error.is_none() {
                self.last_error = Some(reason);
            }
        }
    }

    /// Retries a failed cleanup with exponential backoff, so a held xtables
    /// lock or a stuck rule does not spawn iptables on every main-loop pass.
    fn retry_cleanup(&mut self) {
        if self.cleanup_retry_at.is_some_and(|retry_at| Instant::now() < retry_at) {
            return;
        }
        self.stop();
        if self.active.is_some() || self.stale_cleanup.is_some() {
            self.cleanup_backoff = (self.cleanup_backoff * 2).clamp(CLEANUP_RETRY_MIN, CLEANUP_RETRY_MAX);
            self.cleanup_retry_at = Some(Instant::now() + self.cleanup_backoff);
        } else {
            self.cleanup_backoff = Duration::ZERO;
            self.cleanup_retry_at = None;
        }
    }

    /// Recover old state only when both firewall families can be inspected.
    /// Android creates files/nfqws2 only when it extracts explicit backend assets.
    /// Every explicit start still recovers state, including a custom working directory.
    pub(crate) fn reap_stale_state(&mut self) {
        if self.active.is_some() || self.stale_cleanup.is_some() || !self.files_dir.join("nfqws2").is_dir() {
            return;
        }
        self.begin_stale_cleanup(stale::Cleanup::discover());
    }

    fn begin_stale_cleanup(&mut self, cleanup: stale::Cleanup) {
        self.stale_cleanup = Some(cleanup);
        self.cleanup_backoff = Duration::ZERO;
        self.cleanup_retry_at = None;
        self.retry_cleanup();
    }

    pub(crate) fn shut_down(&mut self) -> Nfqws2Status {
        self.shutdown_requested = true;
        self.stop()
    }

    pub(crate) fn poll_for_exit(&mut self, stopping: bool) -> bool {
        if stopping {
            self.shutdown_requested = true;
        }
        self.poll();
        self.shutdown_complete()
    }

    fn shutdown_complete(&self) -> bool {
        self.shutdown_requested && self.active.is_none() && self.stale_cleanup.is_none()
    }

    pub(crate) fn status(&self) -> Nfqws2Status {
        let active = self.active.as_ref();
        Nfqws2Status {
            running: active.is_some_and(|active| active.child.is_some() && self.last_error.is_none()),
            pid: active.and_then(|active| active.child.as_ref().map(Child::id)),
            owner_pid: active.map(|active| active.config.owner_pid),
            cleanup_pending: self.stale_cleanup.is_some() || (active.is_some() && self.last_error.is_some()),
            capability_error: self.last_error.clone(),
        }
    }

    fn validate(&self, params: StartNfqws2Params) -> io::Result<(ValidatedStart, fs::File)> {
        let binary = private_path(&self.files_dir, Path::new(&params.binary_path))?;
        let directory = private_path(&self.files_dir, Path::new(&params.working_directory))?;
        let binary_metadata = fs::metadata(&binary)?;
        let relative =
            directory.strip_prefix(&self.files_dir).map_err(|_| invalid("nfqws2 working directory escaped"))?;
        let working_directory = pidfile::open_beneath(&self.files_directory, relative)?;
        let directory_metadata = working_directory.metadata()?;
        if !binary_metadata.is_file()
            || binary_metadata.mode() & 0o111 == 0
            || binary_metadata.uid() != self.uid
            || binary_metadata.mode() & 0o022 != 0
            || directory_metadata.uid() != self.uid
            || directory_metadata.mode() & 0o002 != 0
        {
            return Err(invalid("nfqws2 paths must be private app-owned executable and directory"));
        }
        validate_args(&params.args, &self.files_dir, &directory)?;
        let owner_start = owner_identity(params.owner_pid, self.uid)?;
        let protect_path = params
            .protect_path
            .map(|path| {
                let path = private_path(&self.files_dir, Path::new(&path))?;
                let metadata = fs::metadata(&path)?;
                if !metadata.file_type().is_socket() || metadata.uid() != self.uid {
                    return Err(invalid("nfqws2 protect path must be an app-owned Unix socket"));
                }
                Ok(path)
            })
            .transpose()?;
        Ok((
            ValidatedStart {
                binary,
                directory,
                args: params.args,
                owner_pid: params.owner_pid,
                owner_start,
                protect_path,
            },
            working_directory,
        ))
    }
}

fn private_path(base: &Path, path: &Path) -> io::Result<PathBuf> {
    if !path.is_absolute() {
        return Err(invalid("nfqws2 supervisor paths must be absolute"));
    }
    let canonical = fs::canonicalize(path)?;
    if !canonical.starts_with(base) || canonical == base {
        return Err(invalid("nfqws2 path escapes the app directory"));
    }
    Ok(canonical)
}

// Exact names also reject getopt long-option abbreviations of reserved options.
const USER_OPTIONS: &[&str] = &[
    "comment",
    "bind-fix4",
    "bind-fix6",
    "ctrack-timeouts",
    "ctrack-disable",
    "payload-disable",
    "server",
    "ipcache-lifetime",
    "ipcache-hostname",
    "reasm-disable",
    "blob",
    "lua-init",
    "lua-gc",
    "hostlist",
    "hostlist-domains",
    "hostlist-exclude",
    "hostlist-exclude-domains",
    "hostlist-auto",
    "hostlist-auto-fail-threshold",
    "hostlist-auto-fail-time",
    "hostlist-auto-retrans-threshold",
    "hostlist-auto-retrans-maxseq",
    "hostlist-auto-retrans-reset",
    "hostlist-auto-incoming-maxseq",
    "hostlist-auto-udp-in",
    "hostlist-auto-udp-out",
    "new",
    "skip",
    "name",
    "template",
    "import",
    "cookie",
    "filter-l3",
    "filter-tcp",
    "filter-udp",
    "filter-icmp",
    "filter-ipp",
    "filter-l7",
    "filter-ssid",
    "filter-ssid-neg",
    "filter-mark",
    "ipset",
    "ipset-ip",
    "ipset-exclude",
    "ipset-exclude-ip",
    "payload",
    "in-range",
    "out-range",
    "lua-desync",
];

fn validate_args(args: &[String], base: &Path, directory: &Path) -> io::Result<()> {
    if args.is_empty() || args.len() > 256 || args.iter().map(String::len).sum::<usize>() > 256 * 1024 {
        return Err(invalid("invalid nfqws2 option count or size"));
    }
    for argument in args {
        if argument.contains('\0') {
            return Err(invalid("nfqws2 option contains a NUL byte"));
        }
        let option = argument.strip_prefix("--").ok_or_else(|| invalid("nfqws2 requires long options"))?;
        let (name, value) = option.split_once('=').unwrap_or((option, ""));
        if !USER_OPTIONS.contains(&name) {
            return Err(invalid("nfqws2 option is reserved or unsupported"));
        }
        match name {
            "hostlist" | "hostlist-exclude" | "hostlist-auto" | "ipset" | "ipset-exclude" => {
                validate_file_arg(value, base, directory)?;
            }
            "lua-init" if !value.starts_with("@lua/") => {
                return Err(invalid("nfqws2 only loads shipped Lua scripts"));
            }
            "blob" => {
                if let Some(file) = blob_file(value) {
                    validate_file_arg(file, base, directory)?;
                }
            }
            _ => {}
        }
    }
    Ok(())
}

/// Returns the file that nfqws2 reads for a `--blob=name:spec` value, or `None`
/// for inline `0x` hex. Mirrors nfqws2 `item_name` and `parse_filespec`: the
/// spec is `file`, `@file` or `+offset@file`.
fn blob_file(value: &str) -> Option<&str> {
    let spec = value.split_once(':').map_or("", |(_, spec)| spec);
    if spec.starts_with("0x") {
        return None;
    }
    Some(match spec.strip_prefix('+') {
        Some(offset_and_file) => offset_and_file.split_once('@').map_or("", |(_, file)| file),
        None => spec.strip_prefix('@').unwrap_or(spec),
    })
}

fn validate_file_arg(value: &str, base: &Path, directory: &Path) -> io::Result<()> {
    if value.is_empty() {
        return Err(invalid("nfqws2 file argument is empty"));
    }
    let candidate = directory.join(value);
    // Writable host lists need not exist yet. Their parent must already be private.
    let canonical = match fs::symlink_metadata(&candidate) {
        Ok(_) => fs::canonicalize(&candidate)?,
        Err(error) if error.kind() == io::ErrorKind::NotFound => {
            let parent = candidate.parent().ok_or_else(|| invalid("nfqws2 file has no parent"))?;
            let filename = candidate.file_name().ok_or_else(|| invalid("nfqws2 file has no name"))?;
            fs::canonicalize(parent)?.join(filename)
        }
        Err(error) => return Err(error),
    };
    if !canonical.starts_with(base) || canonical == base {
        return Err(invalid("nfqws2 file argument escapes the app directory"));
    }
    Ok(())
}

fn owner_identity(pid: u32, uid: u32) -> io::Result<String> {
    if pid == 0 || pid > i32::MAX as u32 {
        return Err(invalid("invalid nfqws2 app owner PID"));
    }
    let status = fs::read_to_string(format!("/proc/{pid}/status"))?;
    let actual_uid = status
        .lines()
        .find_map(|line| line.strip_prefix("Uid:"))
        .and_then(|uids| uids.split_whitespace().next())
        .and_then(|uid| uid.parse::<u32>().ok());
    if actual_uid != Some(uid) {
        return Err(invalid("nfqws2 owner PID does not belong to the app"));
    }
    let stat = fs::read_to_string(format!("/proc/{pid}/stat"))?;
    owner_start_from_stat(&stat)
}

fn owner_start_from_stat(stat: &str) -> io::Result<String> {
    process_start_from_stat(stat)?.ok_or_else(|| invalid("nfqws2 app owner has exited"))
}

fn process_start_from_stat(stat: &str) -> io::Result<Option<String>> {
    // comm can contain spaces and parentheses; fields after its final ')' start at field 3.
    let (_, fields) = stat.rsplit_once(')').ok_or_else(|| invalid("invalid app process stat"))?;
    let fields: Vec<_> = fields.split_whitespace().collect();
    if matches!(fields.first(), Some(&"Z" | &"X")) {
        return Ok(None);
    }
    fields.get(19).map(|value| Some((*value).to_owned())).ok_or_else(|| invalid("missing app process start time"))
}

fn await_ready(active: &mut ActiveBackend, uid: u32) -> io::Result<()> {
    let started = Instant::now();
    loop {
        if owner_identity(active.config.owner_pid, uid)? != active.config.owner_start {
            return Err(invalid("nfqws2 app owner changed during startup"));
        }
        let Some(child) = active.child.as_mut() else { return Err(io::Error::other("nfqws2 has no child")) };
        if let Some(status) = child.try_wait()? {
            return Err(io::Error::other(format!("nfqws2 exited before queue readiness: {status}")));
        }
        if active.pidfile.read(uid) == Some(child.id()) {
            return Ok(());
        }
        if started.elapsed() >= READY_TIMEOUT {
            return Err(io::Error::new(io::ErrorKind::TimedOut, "nfqws2 queue readiness timed out"));
        }
        std::thread::sleep(Duration::from_millis(25));
    }
}

fn terminate_child(child: &mut Child) -> io::Result<()> {
    if child.try_wait()?.is_some() {
        return Ok(());
    }
    let pid = i32::try_from(child.id()).map_err(|_| invalid("invalid nfqws2 child PID"))?;
    let _ = kill(Pid::from_raw(pid), Signal::SIGTERM);
    let start = Instant::now();
    while start.elapsed() < STOP_TIMEOUT {
        if child.try_wait()?.is_some() {
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(25));
    }
    child.kill()?;
    child.wait()?;
    Ok(())
}

fn firewall_program(name: &str) -> io::Result<PathBuf> {
    let candidates = if cfg!(target_os = "android") {
        vec![PathBuf::from(format!("/system/bin/{name}"))]
    } else {
        ["/usr/sbin", "/sbin", "/usr/bin"].into_iter().map(|dir| Path::new(dir).join(name)).collect()
    };
    candidates
        .into_iter()
        .find(|path| path.is_file())
        .ok_or_else(|| io::Error::new(io::ErrorKind::Unsupported, "IPv4 and IPv6 iptables are required for nfqws2"))
}

fn firewall_programs() -> io::Result<Vec<PathBuf>> {
    ["iptables", "ip6tables"].into_iter().map(firewall_program).collect()
}

fn firewall_commands(uid: u32, helper_pid: u32) -> io::Result<Vec<FirewallCommand>> {
    let mut commands = Vec::new();
    for program in [firewall_program("iptables")?, firewall_program("ip6tables")?] {
        commands.extend(family_commands(program, uid, helper_pid));
    }
    Ok(commands)
}

fn family_commands(program: PathBuf, uid: u32, helper_pid: u32) -> Vec<FirewallCommand> {
    let outgoing = format!("RDP{uid:x}_{helper_pid:x}O");
    let incoming = format!("RDP{uid:x}_{helper_pid:x}I");
    let make = |args: Vec<String>| {
        // Omit -w: a netd lock conflict fails at once, run_firewall retries it until
        // its deadline, and cleanup stays retryable.
        let mut base = vec!["-t".to_owned(), "mangle".to_owned()];
        base.extend(args);
        FirewallCommand { program: program.clone(), args: base }
    };
    let words = |args: &[&str]| args.iter().map(|word| (*word).to_owned()).collect::<Vec<_>>();
    vec![
        make(words(&["-N", &outgoing])),
        make(words(&["-N", &incoming])),
        make(words(&["-A", &outgoing, "-m", "mark", "--mark", BYPASS_MARK, "-j", "RETURN"])),
        make(words(&["-A", &outgoing, "-j", "CONNMARK", "--or-mark", "0x20000000"])),
        make(words(&["-A", &outgoing, "-j", "NFQUEUE", "--queue-num", &QUEUE.to_string(), "--queue-bypass"])),
        make(words(&["-A", &incoming, "-m", "mark", "--mark", BYPASS_MARK, "-j", "RETURN"])),
        make(words(&["-A", &incoming, "-j", "NFQUEUE", "--queue-num", &QUEUE.to_string(), "--queue-bypass"])),
        make(words(&[
            "-A",
            "OUTPUT",
            "!",
            "-o",
            "lo",
            "-m",
            "owner",
            "--uid-owner",
            &uid.to_string(),
            "-j",
            &outgoing,
        ])),
        make(words(&["-A", "INPUT", "!", "-i", "lo", "-m", "connmark", "--mark", CONNECTION_MARK, "-j", &incoming])),
    ]
}

fn inverse(command: &FirewallCommand) -> io::Result<FirewallCommand> {
    let mut undo = command.clone();
    let Some(operation) = undo.args.get_mut(2) else { return Err(invalid("missing firewall operation")) };
    *operation = match operation.as_str() {
        "-N" => "-X",
        "-A" => "-D",
        _ => return Err(invalid("unsupported firewall operation")),
    }
    .to_owned();
    Ok(undo)
}

fn install_rules(
    commands: &[FirewallCommand],
    undo: &mut Vec<FirewallCommand>,
    run: &mut impl FnMut(&FirewallCommand) -> io::Result<()>,
) -> io::Result<()> {
    for command in commands {
        let inverse = inverse(command)?;
        if command.args.get(2).is_some_and(|operation| operation == "-N") {
            match run(&existence_check(&inverse)?) {
                Err(error) if target_absent(&error) => {}
                Err(error) => return Err(error),
                Ok(()) => return Err(io::Error::new(io::ErrorKind::AlreadyExists, "nfqws2 chain already exists")),
            }
        }
        // A timeout can occur after the kernel accepts the mutation.
        undo.push(inverse);
        run(command)?;
    }
    Ok(())
}

fn undo_rules(
    undo: &mut Vec<FirewallCommand>,
    run: &mut impl FnMut(&FirewallCommand) -> io::Result<()>,
) -> io::Result<()> {
    // Stop on a failed deletion: preserve its dependent chain until the next retry.
    while let Some(command) = undo.last() {
        if let Err(error) = run(command) {
            let check = existence_check(command)?;
            if !run(&check).is_err_and(|error| target_absent(&error)) {
                return Err(error);
            }
        }
        undo.pop();
    }
    Ok(())
}

fn existence_check(command: &FirewallCommand) -> io::Result<FirewallCommand> {
    let mut check = command.clone();
    let Some(operation) = check.args.get_mut(2) else { return Err(invalid("missing firewall operation")) };
    *operation = match operation.as_str() {
        "-D" => "-C",
        "-X" | "-F" => "-S",
        _ => return Err(invalid("unsupported firewall cleanup operation")),
    }
    .to_owned();
    Ok(check)
}

#[derive(Debug)]
struct FirewallTargetAbsent;

impl std::fmt::Display for FirewallTargetAbsent {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("owned firewall target is absent")
    }
}

impl std::error::Error for FirewallTargetAbsent {}

fn target_absent(error: &io::Error) -> bool {
    error.get_ref().is_some_and(<dyn std::error::Error + Send + Sync>::is::<FirewallTargetAbsent>)
}

// iptables exits with 4 when another process (netd) holds the xtables lock.
const XTABLES_LOCK_HELD: i32 = 4;
const XTABLES_LOCK_RETRY: Duration = Duration::from_millis(20);

/// Runs one iptables command and retries it while the xtables lock is held,
/// until `deadline`. Commands run without `-w`, so a held lock fails at once.
fn run_firewall(command: &FirewallCommand, deadline: Instant) -> io::Result<()> {
    retry_held_lock(deadline, || run_firewall_once(command, deadline, None))
}

/// Like [`run_firewall`], and returns the standard output of the command.
fn run_firewall_output(command: &FirewallCommand, deadline: Instant) -> io::Result<Vec<u8>> {
    retry_held_lock(deadline, || {
        let mut output = Vec::new();
        run_firewall_once(command, deadline, Some(&mut output)).map(|()| output)
    })
}

fn retry_held_lock<T>(deadline: Instant, mut run: impl FnMut() -> io::Result<T>) -> io::Result<T> {
    loop {
        match run() {
            Err(error)
                if error.kind() == io::ErrorKind::ResourceBusy && Instant::now() + XTABLES_LOCK_RETRY < deadline =>
            {
                std::thread::sleep(XTABLES_LOCK_RETRY);
            }
            result => return result,
        }
    }
}

fn run_firewall_once(command: &FirewallCommand, deadline: Instant, mut output: Option<&mut Vec<u8>>) -> io::Result<()> {
    if Instant::now() >= deadline {
        return Err(io::Error::new(io::ErrorKind::TimedOut, "nfqws2 firewall deadline expired"));
    }
    let mut child = Command::new(&command.program)
        .args(&command.args)
        .stdin(Stdio::null())
        .stdout(if output.is_some() { Stdio::piped() } else { Stdio::null() })
        .stderr(Stdio::null())
        .spawn()?;
    // Drain the pipe while polling, so a large listing cannot fill it and stall the child.
    let mut stdout = child.stdout.take();
    loop {
        let status = match nonblocking_drain(stdout.as_mut(), output.as_deref_mut()).and_then(|()| child.try_wait()) {
            Ok(status) => status,
            Err(error) => {
                let _ = child.kill();
                let _ = child.wait();
                return Err(error);
            }
        };
        if let Some(status) = status {
            nonblocking_drain(stdout.as_mut(), output.as_deref_mut())?;
            return if status.success() {
                Ok(())
            } else if status.code() == Some(1) && matches!(command.args.get(2).map(String::as_str), Some("-C" | "-S")) {
                // iptables uses 1 for a missing exact rule or chain. Other failures,
                // including lock, permission, spawn and timeout errors, remain pending.
                Err(io::Error::new(io::ErrorKind::NotFound, FirewallTargetAbsent))
            } else if status.code() == Some(XTABLES_LOCK_HELD) {
                Err(io::Error::new(io::ErrorKind::ResourceBusy, format!("xtables lock is held: {status}")))
            } else {
                Err(io::Error::other(format!("iptables rejected owned nfqws2 rule: {status}")))
            };
        }
        if Instant::now() >= deadline {
            let _ = child.kill();
            let _ = child.wait();
            return Err(io::Error::new(io::ErrorKind::TimedOut, "nfqws2 firewall deadline expired"));
        }
        std::thread::sleep(Duration::from_millis(5));
    }
}

/// Appends what `pipe` holds now to `output`, without waiting for more.
fn nonblocking_drain(pipe: Option<&mut std::process::ChildStdout>, output: Option<&mut Vec<u8>>) -> io::Result<()> {
    use std::io::Read;

    let (Some(pipe), Some(output)) = (pipe, output) else { return Ok(()) };
    nix::fcntl::fcntl(&*pipe, nix::fcntl::FcntlArg::F_SETFL(nix::fcntl::OFlag::O_NONBLOCK))?;
    let mut chunk = [0u8; 4096];
    loop {
        match pipe.read(&mut chunk) {
            Ok(0) => return Ok(()),
            Ok(read) => output.extend_from_slice(&chunk[..read]),
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => return Ok(()),
            Err(error) if error.kind() == io::ErrorKind::Interrupted => {}
            Err(error) => return Err(error),
        }
    }
}

fn invalid(message: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidInput, message)
}

#[cfg(test)]
mod recovery_tests;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rules_scope_the_app_both_directions_and_exclude_reinjection() {
        let rules = family_commands(PathBuf::from("iptables"), 10234, 567);
        assert_eq!(rules.len(), 9);
        let output = rules[7].args.join(" ");
        assert!(output.contains("OUTPUT ! -o lo -m owner --uid-owner 10234"));
        let input = rules[8].args.join(" ");
        assert!(input.contains("INPUT ! -i lo -m connmark --mark 0x20000000/0x20000000"));
        assert_eq!(rules.iter().filter(|rule| rule.args.contains(&"NFQUEUE".to_owned())).count(), 2);
        assert_eq!(rules.iter().filter(|rule| rule.args.contains(&BYPASS_MARK.to_owned())).count(), 2);
        assert!(
            rules
                .iter()
                .filter(|rule| rule.args.contains(&"NFQUEUE".to_owned()))
                .all(|rule| rule.args.contains(&"--queue-bypass".to_owned()))
        );
        assert!(rules.iter().all(|rule| !rule.args.contains(&"-F".to_owned())));
    }

    #[test]
    fn rule_names_do_not_collide_for_distinct_uid_and_pid_pairs() {
        let short_uid = family_commands(PathBuf::from("iptables"), 10196, 0x141234);
        let long_uid = family_commands(PathBuf::from("iptables"), 2610196, 0x1234);
        assert_ne!(short_uid[0].args, long_uid[0].args, "outgoing chain names collided");
        assert_ne!(short_uid[1].args, long_uid[1].args, "incoming chain names collided");
    }

    #[test]
    fn each_partial_install_can_be_rolled_back_in_reverse_order() {
        let rules = family_commands(PathBuf::from("iptables"), 10234, 567);
        for fail_at in 0..rules.len() {
            let mut undo = Vec::new();
            let mut count = 0;
            let result = install_rules(&rules, &mut undo, &mut |command| {
                if command.args[2] == "-S" {
                    return Err(io::Error::new(io::ErrorKind::NotFound, FirewallTargetAbsent));
                }
                let current = count;
                count += 1;
                if current == fail_at { Err(io::Error::other("injected install failure")) } else { Ok(()) }
            });
            assert!(result.is_err());
            assert_eq!(undo.len(), fail_at + 1);
            let expected: Vec<_> = undo.iter().rev().cloned().collect();
            let mut executed = Vec::new();
            undo_rules(&mut undo, &mut |command| {
                executed.push(command.clone());
                Ok(())
            })
            .expect("rollback");
            assert_eq!(executed, expected);
            assert!(undo.is_empty());
        }
    }

    #[test]
    fn failed_cleanup_preserves_pending_rules_for_retry() {
        let rules = family_commands(PathBuf::from("iptables"), 10234, 567);
        let mut undo = Vec::new();
        install_rules(&rules, &mut undo, &mut |command| {
            if command.args[2] == "-S" {
                Err(io::Error::new(io::ErrorKind::NotFound, FirewallTargetAbsent))
            } else {
                Ok(())
            }
        })
        .expect("install");
        let initial = undo.clone();
        assert!(undo_rules(&mut undo, &mut |_| Err(io::Error::other("busy"))).is_err());
        assert_eq!(undo, initial);
        undo_rules(&mut undo, &mut |_| Ok(())).expect("retry");
        assert!(undo.is_empty());
    }

    #[test]
    fn existing_chain_is_preserved_without_mutation_or_journal() {
        let command = family_commands(PathBuf::from("iptables"), 10234, 567).remove(0);
        let mut undo = Vec::new();
        let mut executed = Vec::new();
        let error = install_rules(std::slice::from_ref(&command), &mut undo, &mut |command| {
            executed.push(command.clone());
            Ok(())
        })
        .expect_err("chain collision");
        assert_eq!(error.kind(), io::ErrorKind::AlreadyExists);
        assert_eq!(executed, [existence_check(&inverse(&command).expect("inverse")).expect("check")]);
        assert!(undo.is_empty());
    }

    #[test]
    fn cleanup_confirms_only_the_exact_missing_target() {
        let rules = family_commands(PathBuf::from("iptables"), 10234, 567);
        for rule in [&rules[0], &rules[7]] {
            let inverse = inverse(rule).expect("inverse");
            let mut undo = vec![inverse.clone()];
            let mut checked = None;
            undo_rules(&mut undo, &mut |command| {
                if command == &inverse {
                    return Err(io::Error::other("failed before effect"));
                }
                checked = Some(command.clone());
                Err(io::Error::new(io::ErrorKind::NotFound, FirewallTargetAbsent))
            })
            .expect("target confirmed absent");
            assert_eq!(checked, Some(existence_check(&inverse).expect("exact check")));
            assert!(undo.is_empty());

            // Missing executable and a failed or successful probe do not prove absence.
            for probe_result in [Ok(()), Err(io::Error::from(io::ErrorKind::NotFound))] {
                let mut probe_result = Some(probe_result);
                let mut undo = vec![inverse.clone()];
                assert!(
                    undo_rules(&mut undo, &mut |command| {
                        if command == &inverse {
                            Err(io::Error::other("uncertain mutation"))
                        } else {
                            probe_result.take().expect("one probe")
                        }
                    })
                    .is_err()
                );
                assert_eq!(undo, std::slice::from_ref(&inverse));
            }
        }
    }

    #[test]
    fn firewall_effect_then_timeout_and_failure_before_effect_are_reconciled() {
        use std::os::unix::fs::PermissionsExt;

        let directory = std::env::temp_dir().join(format!("nfqws2-uncertain-rule-test-{}", std::process::id()));
        fs::create_dir_all(&directory).expect("test directory");
        let program = directory.join("iptables-test");
        let marker = directory.join("owned-rule");
        // This fixture changes only its private marker. It models an iptables
        // commit followed by a stalled process, without touching host firewall state.
        fs::write(
            &program,
            "#!/bin/sh\nmarker=\"${0%/*}/owned-rule\"\ncase \"$3\" in\n-N) : >\"$marker\"; exec sleep 10;;\n-X) rm -f \"$marker\";;\n-S) test -f \"$marker\";;\nesac\n",
        )
        .expect("test runner");
        fs::set_permissions(&program, fs::Permissions::from_mode(0o700)).expect("executable");
        let command = FirewallCommand {
            program: program.clone(),
            args: ["-t", "mangle", "-N", "owned-chain"].map(str::to_owned).to_vec(),
        };
        let mut undo = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(1);
        let error =
            install_rules(std::slice::from_ref(&command), &mut undo, &mut |command| run_firewall(command, deadline))
                .expect_err("effect followed by timeout");
        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(marker.exists());
        assert_eq!(undo.len(), 1);
        let deadline = Instant::now() + Duration::from_secs(1);
        undo_rules(&mut undo, &mut |command| run_firewall(command, deadline)).expect("rollback committed mutation");
        assert!(!marker.exists());
        assert!(undo.is_empty());

        fs::write(
            &program,
            "#!/bin/sh\nmarker=\"${0%/*}/owned-rule\"\ncase \"$3\" in\n-N|-X) exit 1;;\n-S) test -f \"$marker\";;\nesac\n",
        )
        .expect("failure-before-effect runner");
        let deadline = Instant::now() + Duration::from_secs(1);
        assert!(install_rules(&[command], &mut undo, &mut |command| run_firewall(command, deadline)).is_err());
        assert_eq!(undo.len(), 1);
        undo_rules(&mut undo, &mut |command| run_firewall(command, deadline)).expect("confirmed missing target");
        assert!(!marker.exists());
        assert!(undo.is_empty());
        fs::remove_dir_all(directory).expect("remove test directory");
    }

    #[test]
    fn owner_identity_handles_spaces_pid_reuse_and_zombies() {
        let fields = (4..=21).map(|value| value.to_string()).collect::<Vec<_>>().join(" ");
        let first = format!("123 (app name (worker)) S {fields} 999 23");
        let reused = first.replace("999", "1000");
        assert_eq!(owner_start_from_stat(&first).expect("start time"), "999");
        assert_ne!(owner_start_from_stat(&first).expect("first"), owner_start_from_stat(&reused).expect("reused"));
        assert!(owner_start_from_stat(&first.replace(") S ", ") Z ")).is_err());
        assert!(owner_start_from_stat("broken").is_err());
    }

    #[test]
    fn reserved_options_and_abbreviations_are_rejected() {
        for option in [
            "--qnum=1",
            "--q=1",
            "--daemon",
            "--uid=0",
            "--pidfile=/tmp/p",
            "--fwmark=1",
            "--debug=1",
            "--intercept=0",
            "--dry-run",
            "--chdir=/",
            "--user=root",
            "--writable",
            "--",
            "argument",
        ] {
            assert!(
                validate_args(&[option.to_owned()], Path::new("/app/files"), Path::new("/app/files/nfqws2")).is_err(),
                "{option}"
            );
        }
        validate_args(
            &["--lua-desync=fake:blob=test:ttl=4".to_owned(), "--payload=tls_client_hello".to_owned()],
            Path::new("/app/files"),
            Path::new("/app/files/nfqws2"),
        )
        .expect("upstream options");
    }

    fn sleeping_child() -> Child {
        let program = if cfg!(target_os = "android") { "/system/bin/sleep" } else { "/bin/sleep" };
        Command::new(program).arg("10").spawn().expect("sleeping child")
    }

    fn backend_with_child(child: Child) -> Nfqws2Backend {
        let pidfile = PidFile {
            directory: pidfile::open_directory(&std::env::temp_dir()).expect("open fixture directory"),
            name: format!("nfqws2-child-test-{}-{}.pid", std::process::id(), child.id()),
        };
        Nfqws2Backend {
            files_dir: std::env::temp_dir(),
            files_directory: pidfile::open_directory(&std::env::temp_dir()).expect("open fixture directory"),
            uid: 10234,
            last_error: None,
            shutdown_requested: false,
            cleanup_backoff: Duration::ZERO,
            cleanup_retry_at: None,
            stale_cleanup: None,
            active: Some(ActiveBackend {
                config: ValidatedStart {
                    binary: PathBuf::new(),
                    directory: std::env::temp_dir(),
                    args: Vec::new(),
                    owner_pid: 0,
                    owner_start: String::new(),
                    protect_path: None,
                },
                child: Some(child),
                pidfile,
                undo: Vec::new(),
            }),
        }
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn rejected_replacement_reports_an_error_even_while_old_backend_is_running() {
        use std::os::unix::fs::PermissionsExt;

        use ripdpi_root_helper_protocol::{CMD_START_NFQWS2, HelperRequest, PROTOCOL_VERSION};

        let owner_pid = std::process::id();
        let directory = std::env::temp_dir().join(format!("nfqws2-rejected-replacement-{owner_pid}"));
        fs::create_dir_all(&directory).expect("create private directory");
        let directory = directory.canonicalize().expect("private directory");
        let working_directory = directory.join("work");
        fs::create_dir(&working_directory).expect("create private working directory");
        let binary = directory.join("backend");
        fs::write(&binary, "untrusted bytes").expect("write replacement backend");
        fs::set_permissions(&binary, fs::Permissions::from_mode(0o700)).expect("executable bit");

        let mut backend = backend_with_child(sleeping_child());
        backend.files_dir = directory.clone();
        backend.files_directory = pidfile::open_directory(&directory).expect("open fixture files directory");
        backend.uid = fs::metadata(&directory).expect("owner metadata").uid();
        let active = backend.active.as_mut().expect("running backend");
        active.config.owner_pid = owner_pid;
        active.config.owner_start = owner_identity(owner_pid, backend.uid).expect("owner identity");

        let request = HelperRequest {
            protocol_version: Some(PROTOCOL_VERSION),
            command: CMD_START_NFQWS2.to_owned(),
            session_nonce: None,
            params: serde_json::json!({
                "binary_path": binary,
                "working_directory": working_directory,
                "args": ["--lua-init=return true"],
                "owner_pid": owner_pid,
            }),
        };
        let response = crate::dispatch::dispatch_command_with_backend(&request, None, Some(&mut backend)).response;

        backend.stop();
        fs::remove_dir_all(directory).expect("remove private directory");
        assert!(!response.ok, "rejected configuration was acknowledged");
        assert_eq!(response.error.as_deref(), Some("nfqws2 only loads shipped Lua scripts"));
        assert_eq!(response.data["running"], true, "the old backend still owns its process");
    }

    #[test]
    fn stop_and_owner_death_reap_actual_owned_children_within_deadline() {
        for explicit_stop in [true, false] {
            let mut backend = backend_with_child(sleeping_child());
            let started = Instant::now();
            if explicit_stop {
                backend.stop();
            } else {
                backend.poll();
            }
            let status = backend.status();
            assert!(!status.running);
            assert!(!status.cleanup_pending);
            assert_eq!(status.pid, None);
            assert!(started.elapsed() < Duration::from_secs(3));
        }
    }

    #[test]
    fn firewall_deadline_kills_a_slow_command() {
        let program = if cfg!(target_os = "android") { "/system/bin/sleep" } else { "/bin/sleep" };
        let command = FirewallCommand { program: PathBuf::from(program), args: vec!["10".to_owned()] };
        let started = Instant::now();
        let error = run_firewall(&command, started + Duration::from_millis(25)).expect_err("deadline");
        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(started.elapsed() < Duration::from_secs(1));
    }

    #[test]
    fn firewall_retries_a_held_xtables_lock_within_the_deadline() {
        use std::os::unix::fs::PermissionsExt;

        let dir = std::env::temp_dir().join(format!("nfqws2-xtables-lock-test-{}", std::process::id()));
        fs::create_dir_all(&dir).expect("test dir");
        let script = dir.join("iptables");
        // Exit 4 is the iptables code for a held xtables lock; the second run succeeds.
        fs::write(&script, format!("#!/bin/sh\n[ -e {0}/held ] && exit 0\ntouch {0}/held\nexit 4\n", dir.display()))
            .expect("script");
        fs::set_permissions(&script, fs::Permissions::from_mode(0o700)).expect("script mode");
        let command = FirewallCommand { program: script, args: vec!["-t".to_owned(), "mangle".to_owned()] };

        run_firewall(&command, Instant::now() + Duration::from_secs(2)).expect("the retry after the lock succeeds");

        fs::remove_dir_all(dir).expect("remove test dir");
    }

    #[test]
    fn pending_cleanup_retries_back_off_instead_of_running_on_every_poll() {
        use std::os::unix::fs::PermissionsExt;

        let dir = std::env::temp_dir().join(format!("nfqws2-cleanup-backoff-test-{}", std::process::id()));
        fs::create_dir_all(&dir).expect("test dir");
        let script = dir.join("iptables");
        let runs = dir.join("runs");
        fs::write(&script, format!("#!/bin/sh\necho run >> {}\nexit 2\n", runs.display())).expect("script");
        fs::set_permissions(&script, fs::Permissions::from_mode(0o700)).expect("script mode");
        let run_count = || fs::read_to_string(&runs).map_or(0, |text| text.lines().count());

        let mut backend = backend_with_child(sleeping_child());
        backend.stop();
        let active = ActiveBackend {
            config: ValidatedStart {
                binary: PathBuf::new(),
                directory: dir.clone(),
                args: Vec::new(),
                owner_pid: 0,
                owner_start: String::new(),
                protect_path: None,
            },
            child: None,
            pidfile: PidFile {
                directory: pidfile::open_directory(&dir).expect("open fixture directory"),
                name: "nfqws2.pid".to_owned(),
            },
            undo: vec![FirewallCommand {
                program: script,
                args: ["-t", "mangle", "-D", "OUTPUT"].map(str::to_owned).to_vec(),
            }],
        };
        backend.active = Some(active);
        backend.last_error = Some("nfqws2 firewall cleanup failed".to_owned());

        // The main loop polls about ten times a second.
        for _ in 0..5 {
            backend.poll();
        }
        let after_burst = run_count();
        // One cleanup attempt runs the deletion and its existence check.
        assert_eq!(after_burst, 2, "cleanup ran on every poll");
        assert!(backend.status().cleanup_pending);

        std::thread::sleep(Duration::from_millis(250));
        backend.poll();
        assert!(run_count() > after_burst, "cleanup is retried after the backoff");

        fs::remove_dir_all(dir).expect("remove test dir");
    }

    #[test]
    fn requested_shutdown_exits_only_after_owned_state_is_removed() {
        let mut backend = backend_with_child(sleeping_child());
        backend.shutdown_requested = true;
        assert!(!backend.shutdown_complete());
        backend.stop();
        assert!(backend.shutdown_complete());
    }

    #[test]
    fn private_files_reject_traversal_absolute_escape_and_symlink_escape() {
        let dir = std::env::temp_dir().join(format!("nfqws2-path-test-{}", std::process::id()));
        fs::create_dir_all(dir.join("work")).expect("test dir");
        std::os::unix::fs::symlink(std::env::temp_dir(), dir.join("work/outside")).expect("symlink");
        let base = fs::canonicalize(&dir).expect("base");
        let work = base.join("work");
        validate_args(&["--hostlist-auto=new.txt".to_owned()], &base, &work).expect("new private hostlist");
        for file in ["/etc/passwd", "../../outside.txt", "outside/new.txt"] {
            assert!(validate_args(&[format!("--hostlist={file}")], &base, &work).is_err());
        }
        fs::remove_dir_all(dir).expect("remove test dir");
    }

    #[test]
    fn blob_files_are_jailed_in_every_nfqws2_file_spec_form() {
        let dir = std::env::temp_dir().join(format!("nfqws2-blob-test-{}", std::process::id()));
        fs::create_dir_all(dir.join("work")).expect("test dir");
        fs::write(dir.join("work/tls.bin"), [0x16, 0x03, 0x01]).expect("blob");
        let base = fs::canonicalize(&dir).expect("base");
        let work = base.join("work");
        // nfqws2 parse_filespec: name:0xHEX, name:file, name:@file, name:+offset@file.
        for accepted in ["k:0x160301", "k:tls.bin", "k:@tls.bin", "k:+1@tls.bin"] {
            validate_args(&[format!("--blob={accepted}")], &base, &work).expect(accepted);
        }
        for rejected in [
            "k:/etc/passwd",
            "k:@/etc/passwd",
            "k:+5@/etc/passwd",
            "k:../../outside.bin",
            "k:/x@/etc/passwd",
            "k:+5",
            "k",
        ] {
            assert!(validate_args(&[format!("--blob={rejected}")], &base, &work).is_err(), "{rejected}");
        }
        fs::remove_dir_all(dir).expect("remove test dir");
    }
}
