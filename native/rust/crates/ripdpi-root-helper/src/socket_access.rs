use std::fs;
use std::io;
use std::os::unix::fs::{FileTypeExt, MetadataExt, OpenOptionsExt};
use std::os::unix::net::UnixStream;
use std::path::Path;

pub(crate) fn prepare(path: &Path) -> io::Result<u32> {
    let parent = path.parent().ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
    let directory =
        fs::OpenOptions::new().read(true).custom_flags(libc::O_DIRECTORY | libc::O_NOFOLLOW).open(parent)?;
    let owner = directory.metadata()?;
    prepare_inode(&directory, path, owner.uid(), owner.gid())?;
    #[cfg(target_os = "android")]
    restore_android_label(path);
    Ok(owner.uid())
}

#[cfg(any(target_os = "linux", target_os = "android"))]
fn prepare_inode(directory: &fs::File, path: &Path, uid: u32, gid: u32) -> io::Result<()> {
    use nix::fcntl::{OFlag, openat};
    use nix::sys::stat::Mode;
    use std::os::fd::AsRawFd;
    use std::os::unix::fs::PermissionsExt;

    let name = path.file_name().ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
    let socket =
        fs::File::from(openat(directory, name, OFlag::O_PATH | OFlag::O_NOFOLLOW | OFlag::O_CLOEXEC, Mode::empty())?);
    require_socket(&socket.metadata()?)?;
    // The descriptor pins the inode even if the app replaces its directory entry.
    let descriptor = format!("/proc/self/fd/{}", socket.as_raw_fd());
    std::os::unix::fs::chown(&descriptor, Some(uid), Some(gid))?;
    fs::set_permissions(descriptor, fs::Permissions::from_mode(0o600))
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
fn prepare_inode(directory: &fs::File, path: &Path, uid: u32, gid: u32) -> io::Result<()> {
    use nix::sys::stat::{FchmodatFlags, Mode, fchmodat};

    require_socket(&fs::symlink_metadata(path)?)?;
    std::os::unix::fs::lchown(path, Some(uid), Some(gid))?;
    let name = path.file_name().ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
    fchmodat(directory, name, Mode::S_IRUSR | Mode::S_IWUSR, FchmodatFlags::NoFollowSymlink)?;
    Ok(())
}

fn require_socket(metadata: &fs::Metadata) -> io::Result<()> {
    if metadata.file_type().is_socket() {
        Ok(())
    } else {
        Err(io::Error::new(io::ErrorKind::InvalidInput, "root-helper endpoint must be a socket"))
    }
}

pub(crate) fn authorize_peer(stream: &UnixStream, app_uid: u32) -> io::Result<()> {
    use nix::sys::socket::{getsockopt, sockopt};

    #[cfg(any(target_os = "linux", target_os = "android"))]
    let uid = getsockopt(stream, sockopt::PeerCredentials)?.uid();
    #[cfg(not(any(target_os = "linux", target_os = "android")))]
    let uid = getsockopt(stream, sockopt::LocalPeerCred)?.uid();

    if uid == app_uid || uid == 0 {
        Ok(())
    } else {
        Err(io::Error::new(io::ErrorKind::PermissionDenied, "root-helper peer is not authorized"))
    }
}

#[cfg(target_os = "android")]
fn restore_android_label(path: &Path) {
    use std::process::Command;
    use tracing::warn;

    match Command::new("/system/bin/restorecon").arg(path).status() {
        Ok(status) if status.success() => {}
        Ok(status) => warn!(?status, "restorecon failed for root-helper socket"),
        Err(error) => warn!(%error, "failed to execute restorecon for root-helper socket"),
    }
}

#[cfg(test)]
mod tests {
    use std::fs;
    use std::io;
    use std::os::unix::fs::{PermissionsExt, symlink};

    #[test]
    fn setup_rejects_symlink_and_preserves_target_permissions() {
        let directory = std::env::temp_dir().join(format!("ripdpi-socket-access-{}", std::process::id()));
        fs::create_dir(&directory).expect("create test directory");
        let target = directory.join("target");
        let socket = directory.join("socket");
        fs::write(&target, b"fixture").expect("create target");
        fs::set_permissions(&target, fs::Permissions::from_mode(0o644)).expect("set target mode");
        symlink(&target, &socket).expect("create symlink");

        let result = super::prepare(&socket);
        let mode = fs::metadata(&target).expect("target metadata").permissions().mode() & 0o777;
        fs::remove_dir_all(directory).expect("remove test directory");

        assert_eq!(result.expect_err("symlink rejected").kind(), io::ErrorKind::InvalidInput);
        assert_eq!(mode, 0o644);
    }
}
