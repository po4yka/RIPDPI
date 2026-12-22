use std::collections::BTreeMap;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::process::{Child, Command, Output, Stdio};
use std::time::{Duration, Instant};

use local_network_fixture::WebTunnelFixture;
use ripdpi_webtunnel::pt::{ManagedClientEnvironment, decode_pt_auth_args, parse_client_pt_args, pt_client_transcript};

const CONFIGURED_BRIDGE: &str = "url=https://bridge.example/secret";

#[test]
fn managed_client_transcript_advertises_webtunnel_socks5() {
    let env = managed_env("webtunnel");
    let config = ManagedClientEnvironment::parse(&env).expect("managed client env");
    let transcript = pt_client_transcript(&config, "127.0.0.1:43123".parse().expect("listener address"));

    assert_eq!(
        transcript,
        vec!["VERSION 1".to_owned(), "CMETHOD webtunnel socks5 127.0.0.1:43123".to_owned(), "CMETHODS DONE".to_owned(),],
        "PT spec client setup requires VERSION, CMETHOD, and CMETHODS DONE; RIPDPI parses the CMETHOD line",
    );
}

#[test]
fn managed_client_transcript_omits_cmethod_for_unrequested_transport() {
    let env = managed_env("snowflake,obfs4");
    let config = ManagedClientEnvironment::parse(&env).expect("managed client env");
    let transcript = pt_client_transcript(&config, "127.0.0.1:43123".parse().expect("listener address"));

    assert_eq!(transcript, vec!["VERSION 1".to_owned(), "CMETHODS DONE".to_owned()]);
}

#[test]
fn managed_client_env_rejects_missing_or_unsupported_version() {
    let mut missing = managed_env("webtunnel");
    missing.remove("TOR_PT_MANAGED_TRANSPORT_VER");
    assert_eq!(
        ManagedClientEnvironment::parse(&missing).expect_err("missing version").to_string(),
        "TOR_PT_MANAGED_TRANSPORT_VER is required",
    );

    let mut unsupported = managed_env("webtunnel");
    unsupported.insert("TOR_PT_MANAGED_TRANSPORT_VER".to_owned(), "2".to_owned());
    assert_eq!(
        ManagedClientEnvironment::parse(&unsupported).expect_err("unsupported version").to_string(),
        "unsupported TOR_PT_MANAGED_TRANSPORT_VER: 2",
    );
}

#[test]
fn binary_negotiates_supported_version_from_a_list() {
    for versions in ["1", "2,1", "1,1a,2b,this_is_a_valid_ver"] {
        let mut env = managed_env("webtunnel");
        env.insert("TOR_PT_MANAGED_TRANSPORT_VER".to_owned(), versions.to_owned());
        let output = run_managed_binary(&env, false);
        assert!(output.status.success(), "{versions}: {output:?}");
        let stdout = String::from_utf8(output.stdout).expect("PT stdout UTF-8");
        let lines = stdout.lines().collect::<Vec<_>>();
        assert_eq!(lines.len(), 3, "one VERSION and a complete client transcript");
        assert_eq!(lines[0], "VERSION 1");
        let address = lines[1].strip_prefix("CMETHOD webtunnel socks5 ").expect("SOCKS listener");
        assert!(address.parse::<SocketAddr>().expect("listener address").ip().is_loopback());
        assert_eq!(lines[2], "CMETHODS DONE");
    }
}

#[test]
fn binary_reports_version_and_environment_errors_on_stdout() {
    for (key, value, expected) in [
        ("TOR_PT_MANAGED_TRANSPORT_VER", None, "ENV-ERROR TOR_PT_MANAGED_TRANSPORT_VER is required\n"),
        ("TOR_PT_MANAGED_TRANSPORT_VER", Some("2,3"), "VERSION-ERROR no-version\n"),
        ("TOR_PT_MANAGED_TRANSPORT_VER", Some("1,,2"), "ENV-ERROR TOR_PT_MANAGED_TRANSPORT_VER is malformed\n"),
        ("TOR_PT_MANAGED_TRANSPORT_VER", Some("1, 2"), "ENV-ERROR TOR_PT_MANAGED_TRANSPORT_VER is malformed\n"),
        ("TOR_PT_MANAGED_TRANSPORT_VER", Some("1,é"), "ENV-ERROR TOR_PT_MANAGED_TRANSPORT_VER is malformed\n"),
        ("TOR_PT_STATE_LOCATION", None, "VERSION 1\nENV-ERROR TOR_PT_STATE_LOCATION is required\n"),
        ("TOR_PT_STATE_LOCATION", Some("relative"), "VERSION 1\nENV-ERROR TOR_PT_STATE_LOCATION must be absolute\n"),
        ("TOR_PT_CLIENT_TRANSPORTS", None, "VERSION 1\nENV-ERROR TOR_PT_CLIENT_TRANSPORTS is required\n"),
        ("TOR_PT_CLIENT_TRANSPORTS", Some(",,"), "VERSION 1\nENV-ERROR TOR_PT_CLIENT_TRANSPORTS is required\n"),
        ("TOR_PT_PROXY", Some("socks5://127.0.0.1:1080"), "VERSION 1\nPROXY-ERROR upstream proxies are unsupported\n"),
    ] {
        let mut env = managed_env("webtunnel");
        if let Some(value) = value {
            env.insert(key.to_owned(), value.to_owned());
        } else {
            env.remove(key);
        }
        let output = run_managed_binary(&env, false);
        assert!(!output.status.success(), "{key}={value:?} must fail");
        assert_eq!(String::from_utf8(output.stdout).expect("PT stdout UTF-8"), expected, "{key}={value:?}");
    }
}

#[test]
fn binary_ignores_unknown_transports() {
    let output = run_managed_binary(&managed_env("snowflake,obfs4"), false);
    assert!(output.status.success(), "{output:?}");
    assert_eq!(output.stdout, b"VERSION 1\nCMETHODS DONE\n");
}

#[cfg(unix)]
#[test]
fn binary_reports_listener_initialization_failure_as_cmethod_error() {
    let output = run_managed_binary(&managed_env("webtunnel"), true);
    assert!(!output.status.success(), "the descriptor limit must prevent listener initialization");
    let stdout = String::from_utf8(output.stdout).expect("PT stdout UTF-8");
    let lines = stdout.lines().collect::<Vec<_>>();
    assert_eq!(lines.len(), 3, "{stdout:?}; stderr: {:?}", output.stderr);
    assert_eq!(lines[0], "VERSION 1");
    assert!(lines[1].starts_with("CMETHOD-ERROR webtunnel "), "{stdout:?}");
    assert_eq!(lines[2], "CMETHODS DONE");
}

#[test]
fn binary_does_not_listen_without_a_configured_bridge() {
    for bridge in [None, Some(""), Some("cert=abc"), Some("url=http://bridge.example/secret")] {
        let output = run_managed_binary_for(bridge, &managed_env("webtunnel"), false);
        assert!(!output.status.success(), "{bridge:?} must fail");
        assert_eq!(
            String::from_utf8(output.stdout).expect("PT stdout UTF-8"),
            "VERSION 1\nCMETHOD-ERROR webtunnel no valid bridge is configured\nCMETHODS DONE\n",
            "{bridge:?}",
        );
        assert!(!String::from_utf8_lossy(&output.stderr).contains("secret"), "the bridge path must stay private");
    }
}

fn run_managed_binary(env: &BTreeMap<String, String>, restrict_descriptors: bool) -> Output {
    run_managed_binary_for(Some(CONFIGURED_BRIDGE), env, restrict_descriptors)
}

fn run_managed_binary_for(bridge: Option<&str>, env: &BTreeMap<String, String>, restrict_descriptors: bool) -> Output {
    let binary = env!("CARGO_BIN_EXE_ripdpi-webtunnel");
    let mut command = if restrict_descriptors {
        let mut command = Command::new("/bin/sh");
        // Only the child loses file descriptors. Listener initialization fails
        // through the real OS, without an injected production test seam.
        command.args(["-c", "ulimit -n 4; exec \"$@\"", "pt-bind-test", binary]);
        command
    } else {
        Command::new(binary)
    };
    let mut child = command
        .args(bridge)
        .env_clear()
        .envs(env)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn PT helper");
    let deadline = Instant::now() + Duration::from_secs(5);
    while child.try_wait().expect("poll PT helper").is_none() {
        if Instant::now() >= deadline {
            child.kill().expect("stop stalled PT helper");
            let output = child.wait_with_output().expect("reap stalled PT helper");
            panic!("PT helper did not exit: {output:?}");
        }
        std::thread::sleep(Duration::from_millis(10));
    }
    child.wait_with_output().expect("read PT helper output")
}

#[test]
fn pt_auth_args_match_ripdpi_kotlin_split_contract() {
    assert_eq!(
        decode_pt_auth_args(b"url=https://front.example/secret", &[0x00]).expect("single field"),
        "url=https://front.example/secret",
    );

    let mut payload = "url=https://front.example/secret;utls=hellochrome_auto;pad=".to_owned();
    payload.push_str(&"x".repeat(260));
    let bytes = payload.as_bytes();
    let decoded = decode_pt_auth_args(&bytes[..255], &bytes[255..]).expect("split RFC1929 fields");
    assert_eq!(decoded, payload);
}

#[test]
fn pt_client_args_parse_escaped_semicolon_and_backslash() {
    let config = parse_client_pt_args(
        r"url=https://front.example/a\;b;utls=hellochrome_auto;servername=real.example;cert=abc\\def",
    )
    .expect("client PT args");

    assert_eq!(config.url, "https://front.example/a;b");
    assert_eq!(config.secret_path, "/a;b");
    assert_eq!(config.servername, "real.example");
    assert_eq!(config.utls, "hellochrome_auto");
    assert_eq!(config.cert.as_deref(), Some(r"abc\def"));
}

// Cases derived from goptlib v1.6.0 args_test.go and Args.Get.
#[test]
fn pt_client_args_preserve_opaque_extensions_and_escaped_keys() {
    for extension in ["note=two words", "key=a\nb", r"url\=extension=opaque", r"\;=\;;\\=\;", r"key="] {
        let config = parse_client_pt_args(&format!("url=https://front.example/secret;{extension}"))
            .expect("valid extension argument");
        assert_eq!(config.url, "https://front.example/secret", "{extension}");
        assert_eq!(config.secret_path, "/secret", "{extension}");
    }
}

#[test]
fn pt_client_args_decode_reference_value_cases() {
    for (encoded, expected) in [
        ("=", "="),
        ("b=c", "b=c"),
        ("bc==", "bc=="),
        ("a\nb", "a\nb"),
        (r"value\;", "value;"),
        (r"value\=", "value="),
        (r"value\\", r"value\"),
        (r"\value", "value"),
        ("two words", "two words"),
    ] {
        let config = parse_client_pt_args(&format!("url=https://front.example/secret;version={encoded}"))
            .expect("reference value case");
        assert_eq!(config.version.as_deref(), Some(expected), "{encoded}");
    }
}

#[test]
fn pt_client_args_use_first_value_for_repeated_options() {
    let config =
        parse_client_pt_args("url=https://first.example/secret;url=https://second.example/path;version=1;version=2")
            .expect("repeated arguments");
    assert_eq!(config.url, "https://first.example/secret");
    assert_eq!(config.version.as_deref(), Some("1"));
}

#[test]
fn pt_client_args_reject_reference_malformed_entries() {
    for suffix in [
        "key",
        "key\\",
        "=value",
        "==value",
        "==key=value",
        "key=value\\",
        "a=b;key=value\\",
        "a;b=c",
        ";",
        "key=value;",
        ";key=value",
        "key\\=value",
        "key=value;;other=value",
    ] {
        assert!(
            parse_client_pt_args(&format!("url=https://front.example/secret;{suffix}")).is_err(),
            "malformed entry {suffix:?} should be rejected",
        );
    }
}

#[test]
fn binary_managed_client_prints_listener_and_exits_on_stdin_close() {
    let (mut child, listener) = spawn_managed_client(CONFIGURED_BRIDGE);

    retry_connect(listener);
    stop_managed_client(&mut child);
}

/// The production PT binary must verify the bridge certificate before it sends
/// the secret WebTunnel path. The fixture serves a self-signed certificate that
/// no bundled root trusts, so an on-path attacker with such a certificate must
/// get neither a SOCKS success nor the HTTP Upgrade request.
#[test]
fn binary_rejects_untrusted_bridge_certificate_before_sending_secret_path() {
    let fixture = WebTunnelFixture::start("/secret").expect("start WebTunnel fixture");
    let pt_args = format!("url={};addr={};servername=localhost", fixture.url(), fixture.addr());
    parse_client_pt_args(&pt_args).expect("fixture PT args parse");
    let (mut child, listener) = spawn_managed_client(&pt_args);
    let reply = socks5_connect_with_pt_args(listener, &pt_args);
    stop_managed_client(&mut child);

    assert_ne!(reply, 0x00, "SOCKS CONNECT must fail when the bridge certificate is not trusted");
    assert!(
        fixture.observed_requests().is_empty(),
        "the secret path must not reach a bridge with an unverified certificate: {:?}",
        fixture.observed_requests(),
    );
}

#[test]
fn binary_refuses_a_bridge_that_is_not_configured() {
    let foreign = TcpListener::bind("127.0.0.1:0").expect("bind foreign server");
    foreign.set_nonblocking(true).expect("non-blocking foreign server");
    let address = foreign.local_addr().expect("foreign address");
    let (mut child, listener) = spawn_managed_client(CONFIGURED_BRIDGE);

    for pt_args in [
        format!("url=https://{address}/secret"),
        format!("{CONFIGURED_BRIDGE};addr={address}"),
        format!("addr={address};{CONFIGURED_BRIDGE}"),
    ] {
        let reply = socks5_connect_with_pt_args(listener, &pt_args);
        assert_ne!(reply, 0x00, "{pt_args}");
        let dialed = foreign.accept();
        assert!(dialed.is_err(), "another app must not reach its own server through the helper: {pt_args}");
    }
    stop_managed_client(&mut child);
}

#[test]
fn binary_dials_the_configured_bridge_with_reordered_arguments() {
    let server = TcpListener::bind("127.0.0.1:0").expect("bind bridge");
    server.set_nonblocking(true).expect("non-blocking bridge");
    let address = server.local_addr().expect("bridge address");
    let (mut child, listener) = spawn_managed_client(&format!(r"url=https://localhost/a\;b\=c;addr={address}"));

    let client = std::thread::spawn(move || {
        socks5_connect_with_pt_args(listener, &format!(r"addr={address};url=https://localhost/a\;b=c"))
    });
    let deadline = Instant::now() + Duration::from_secs(5);
    let dialed = loop {
        match server.accept() {
            Err(_) if Instant::now() < deadline => std::thread::sleep(Duration::from_millis(10)),
            outcome => break outcome.is_ok(),
        }
    };
    assert_ne!(client.join().expect("SOCKS client"), 0x00, "the closed bridge connection must fail the CONNECT");
    stop_managed_client(&mut child);
    assert!(dialed, "the configured bridge must be dialed");
}

/// Connections past the concurrency cap are closed at once instead of each
/// costing a thread or task. 128 idle clients fill the cap while their SOCKS
/// handshakes wait; the next client must be closed without a reply.
#[test]
fn binary_closes_connections_past_the_concurrency_cap() {
    const CAP: usize = 128;
    let (mut child, listener) = spawn_managed_client(CONFIGURED_BRIDGE);

    let idle: Vec<TcpStream> = (0..CAP).map(|_| retry_connect(listener)).collect();
    // Give the accept loop time to take every idle connection.
    std::thread::sleep(Duration::from_millis(500));
    let mut extra = retry_connect(listener);
    extra.set_read_timeout(Some(Duration::from_secs(3))).expect("set read timeout");
    extra.write_all(&[0x05, 0x01, 0x00]).ok();
    let mut byte = [0_u8; 1];
    let outcome = extra.read(&mut byte);
    drop(idle);
    stop_managed_client(&mut child);

    use std::io::ErrorKind::{BrokenPipe, ConnectionAborted, ConnectionReset};
    assert!(
        matches!(outcome, Ok(0))
            || matches!(&outcome, Err(error) if matches!(error.kind(), ConnectionReset | BrokenPipe | ConnectionAborted)),
        "a connection past the cap must be closed without a SOCKS reply: {outcome:?}"
    );
}

/// Clients that trickle their SOCKS handshake one byte at a time must not
/// hold the connection slots: the whole handshake has one deadline, so they
/// are cut when it passes and a new client is served again.
#[test]
fn binary_cuts_trickling_handshakes_and_serves_new_clients() {
    const CAP: usize = 128;
    let (mut child, listener) = spawn_managed_client(CONFIGURED_BRIDGE);

    // A greeting that offers 255 methods can be trickled for minutes.
    let mut slow: Vec<TcpStream> = (0..CAP).map(|_| retry_connect(listener)).collect();
    let started = Instant::now();
    let mut trickled = 0_u8;
    while started.elapsed() < Duration::from_secs(13) {
        let byte = if trickled == 0 {
            0x05
        } else if trickled == 1 {
            0xFF
        } else {
            0x00
        };
        for stream in &mut slow {
            let _ = stream.write_all(&[byte]);
        }
        trickled = trickled.saturating_add(1);
        std::thread::sleep(Duration::from_secs(1));
    }

    let mut fresh = retry_connect(listener);
    fresh.set_read_timeout(Some(Duration::from_secs(3))).expect("set read timeout");
    fresh.write_all(&[0x05, 0x01, 0x00]).expect("write greeting");
    let mut method = [0_u8; 2];
    let served = fresh.read_exact(&mut method);
    drop(slow);
    stop_managed_client(&mut child);

    assert!(served.is_ok(), "a new client must be served once slow handshakes hit the deadline: {served:?}");
    assert_eq!(method, [0x05, 0x00]);
}

fn spawn_managed_client(bridge: &str) -> (Child, SocketAddr) {
    let mut child = Command::new(env!("CARGO_BIN_EXE_ripdpi-webtunnel"))
        .arg(bridge)
        .env("TOR_PT_MANAGED_TRANSPORT_VER", "1")
        .env("TOR_PT_STATE_LOCATION", temp_state_dir())
        .env("TOR_PT_CLIENT_TRANSPORTS", "webtunnel")
        .env("TOR_PT_EXIT_ON_STDIN_CLOSE", "1")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn ripdpi-webtunnel");

    let stdout = child.stdout.take().expect("child stdout");
    let mut reader = BufReader::new(stdout);
    let mut lines = Vec::new();
    for _ in 0..3 {
        let mut line = String::new();
        reader.read_line(&mut line).expect("read PT line");
        lines.push(line.trim_end().to_owned());
    }

    assert_eq!(lines[0], "VERSION 1");
    let listener = lines[1]
        .strip_prefix("CMETHOD webtunnel socks5 ")
        .expect("CMETHOD webtunnel socks5 line")
        .parse::<SocketAddr>()
        .expect("listener socket address");
    assert_eq!(lines[2], "CMETHODS DONE");
    (child, listener)
}

fn stop_managed_client(child: &mut Child) {
    drop(child.stdin.take());

    let deadline = Instant::now() + Duration::from_secs(5);
    loop {
        if let Some(status) = child.try_wait().expect("poll child") {
            assert!(status.success(), "child should exit successfully after stdin close: {status}");
            break;
        }
        assert!(Instant::now() < deadline, "child did not exit after stdin close");
        std::thread::sleep(Duration::from_millis(25));
    }
}

/// Drive a SOCKS5 CONNECT through the PT listener with the bridge arguments in
/// the RFC1929 username, as tor does. Returns the SOCKS reply code.
///
/// The greeting, auth, and CONNECT request go out in one write: the PT reads the
/// accepted socket without waiting, and on macOS that socket inherits the
/// listener's non-blocking mode, so a byte that arrives late reads as an error.
fn socks5_connect_with_pt_args(listener: SocketAddr, pt_args: &str) -> u8 {
    let username = u8::try_from(pt_args.len()).expect("PT args fit in one RFC1929 field");
    let target = b"example.com";
    let mut request = vec![0x05, 0x01, 0x02, 0x01, username];
    request.extend_from_slice(pt_args.as_bytes());
    request.extend_from_slice(&[0x01, 0x00]);
    request.extend_from_slice(&[0x05, 0x01, 0x00, 0x03, target.len() as u8]);
    request.extend_from_slice(target);
    request.extend_from_slice(&443_u16.to_be_bytes());

    let mut stream = retry_connect(listener);
    stream.set_read_timeout(Some(Duration::from_secs(20))).expect("set SOCKS read timeout");
    stream.write_all(&request).expect("write SOCKS greeting, auth, and CONNECT");

    let mut method = [0_u8; 2];
    stream.read_exact(&mut method).expect("read SOCKS method");
    assert_eq!(method, [0x05, 0x02], "PT must select username/password auth");
    let mut auth_reply = [0_u8; 2];
    stream.read_exact(&mut auth_reply).expect("read RFC1929 reply");
    assert_eq!(auth_reply, [0x01, 0x00], "PT must accept the bridge arguments");
    let mut reply = [0_u8; 10];
    stream.read_exact(&mut reply).expect("read SOCKS reply");
    reply[1]
}

fn managed_env(transports: &str) -> BTreeMap<String, String> {
    BTreeMap::from([
        ("TOR_PT_MANAGED_TRANSPORT_VER".to_owned(), "1".to_owned()),
        ("TOR_PT_STATE_LOCATION".to_owned(), temp_state_dir()),
        ("TOR_PT_CLIENT_TRANSPORTS".to_owned(), transports.to_owned()),
        ("TOR_PT_EXIT_ON_STDIN_CLOSE".to_owned(), "1".to_owned()),
    ])
}

fn temp_state_dir() -> String {
    std::env::temp_dir().join(format!("ripdpi-webtunnel-pt-{}", std::process::id())).to_string_lossy().into_owned()
}

fn retry_connect(listener: SocketAddr) -> TcpStream {
    let deadline = Instant::now() + Duration::from_secs(5);
    loop {
        match TcpStream::connect(listener) {
            Ok(stream) => return stream,
            Err(error) if Instant::now() < deadline => {
                let _ = error;
                std::thread::sleep(Duration::from_millis(25));
            }
            Err(error) => panic!("connect to advertised listener {listener}: {error}"),
        }
    }
}
