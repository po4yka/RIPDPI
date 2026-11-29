use std::fs::File;
use std::io::{self, Read};
use std::os::unix::fs::MetadataExt;
use std::path::{Component, Path};

use nix::errno::Errno;
use nix::fcntl::{OFlag, open, openat};
use nix::sys::stat::Mode;
use nix::unistd::{UnlinkatFlags, unlinkat};

const MAX_PID_BYTES: u64 = 16;
const DIRECTORY_FLAGS: OFlag = OFlag::O_DIRECTORY.union(OFlag::O_NOFOLLOW).union(OFlag::O_CLOEXEC);

pub(super) fn open_directory(path: &Path) -> io::Result<File> {
    Ok(File::from(open(path, DIRECTORY_FLAGS, Mode::empty())?))
}

pub(super) fn open_beneath(anchor: &File, path: &Path) -> io::Result<File> {
    let mut directory = anchor.try_clone()?;
    for component in path.components() {
        let Component::Normal(name) = component else { return Err(io::ErrorKind::InvalidInput.into()) };
        directory = File::from(openat(&directory, name, DIRECTORY_FLAGS, Mode::empty())?);
    }
    Ok(directory)
}

pub(super) struct PidFile {
    pub(super) directory: File,
    pub(super) name: String,
}

impl PidFile {
    pub(super) fn read(&self, app_uid: u32) -> Option<u32> {
        let flags = OFlag::O_NOFOLLOW | OFlag::O_NONBLOCK | OFlag::O_CLOEXEC;
        let file = File::from(openat(&self.directory, self.name.as_str(), flags, Mode::empty()).ok()?);
        let metadata = file.metadata().ok()?;
        if !metadata.is_file() || metadata.uid() != app_uid {
            return None;
        }
        let mut contents = String::new();
        file.take(MAX_PID_BYTES + 1).read_to_string(&mut contents).ok()?;
        if contents.len() > MAX_PID_BYTES as usize {
            return None;
        }
        contents.trim().parse().ok()
    }

    pub(super) fn remove(&self) -> io::Result<()> {
        match unlinkat(&self.directory, self.name.as_str(), UnlinkatFlags::NoRemoveDir) {
            Ok(()) | Err(Errno::ENOENT) => Ok(()),
            Err(error) => Err(error.into()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::os::unix::fs::symlink;

    #[test]
    fn nested_directory_walk_refuses_symlink_components() {
        let base = std::env::temp_dir().join(format!("nfqws2-pidfile-walk-{}", std::process::id()));
        fs::create_dir_all(base.join("nested/work")).expect("create fixture directories");
        let anchor = open_directory(&base).expect("pin fixture directory");
        assert!(open_beneath(&anchor, Path::new("nested/work")).is_ok());

        fs::rename(base.join("nested"), base.join("moved")).expect("move fixture");
        symlink("moved", base.join("nested")).expect("link fixture");
        assert!(open_beneath(&anchor, Path::new("nested/work")).is_err());
        fs::remove_dir_all(base).expect("remove fixture directory");
    }

    #[test]
    fn parses_only_a_bounded_regular_pidfile_of_the_app() {
        let base = std::env::temp_dir().join(format!("nfqws2-pidfile-read-{}", std::process::id()));
        fs::create_dir(&base).expect("create fixture directory");
        let pidfile = PidFile { directory: open_directory(&base).expect("open fixture directory"), name: "pid".into() };
        let uid = pidfile.directory.metadata().expect("fixture metadata").uid();
        let path = base.join(&pidfile.name);
        fs::write(&path, "12345\n").expect("write PID");
        assert_eq!(pidfile.read(uid), Some(12345));
        assert_eq!(pidfile.read(uid.wrapping_add(1)), None);

        fs::write(&path, "12345                  \n").expect("write oversized PID");
        assert_eq!(pidfile.read(uid), None);
        fs::rename(&path, base.join("target")).expect("move fixture");
        fs::write(base.join("target"), "12345\n").expect("write target fixture");
        symlink("target", &path).expect("link fixture");
        assert_eq!(pidfile.read(uid), None);
        fs::remove_dir_all(base).expect("remove fixture directory");
    }

    #[test]
    fn path_replacement_does_not_redirect_pidfile_cleanup() {
        let base = std::env::temp_dir().join(format!("nfqws2-pidfile-remove-{}", std::process::id()));
        let original = base.join("work");
        let moved = base.join("moved");
        fs::create_dir_all(&original).expect("create fixture directory");
        let pidfile =
            PidFile { directory: open_directory(&original).expect("open fixture directory"), name: "pid".into() };
        fs::write(original.join(&pidfile.name), "12345\n").expect("write owned PID");
        fs::rename(&original, &moved).expect("move owned directory");
        fs::create_dir(&original).expect("replace original path");
        fs::write(original.join(&pidfile.name), "54321\n").expect("write replacement PID");

        pidfile.remove().expect("remove only the owned PID");
        assert!(!moved.join(&pidfile.name).exists());
        assert_eq!(fs::read_to_string(original.join(&pidfile.name)).expect("replacement PID"), "54321\n");
        fs::remove_dir_all(base).expect("remove fixture directory");
    }
}
