use std::io;
use std::os::fd::{AsRawFd, RawFd};
use std::time::Duration;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Interest {
    Read,
    Write,
}

#[derive(Clone, Copy)]
#[repr(transparent)]
pub struct PollFd(libc::pollfd);

impl PollFd {
    pub fn new(fd: RawFd, interest: Interest) -> Self {
        let events = match interest {
            Interest::Read => libc::POLLIN,
            Interest::Write => libc::POLLOUT,
        };
        Self(libc::pollfd { fd, events, revents: 0 })
    }

    pub fn is_ready(&self) -> bool {
        self.0.revents & (self.0.events | libc::POLLERR | libc::POLLHUP | libc::POLLNVAL) != 0
    }
}

pub fn poll(fds: &mut [PollFd], timeout: Duration) -> io::Result<usize> {
    let millis = if timeout.is_zero() {
        0
    } else {
        libc::c_int::try_from(timeout.as_millis()).unwrap_or(libc::c_int::MAX).max(1)
    };
    // SAFETY: `PollFd` is `repr(transparent)` over `libc::pollfd`, so the pointer and
    // length describe the live, initialized, exclusively borrowed slice. `poll` only
    // reads and writes within it and does not retain it. An invalid or negative
    // descriptor is reported in `revents` or ignored, never dereferenced.
    let ready = unsafe { libc::poll(fds.as_mut_ptr().cast::<libc::pollfd>(), fds.len() as libc::nfds_t, millis) };
    usize::try_from(ready).map_err(|_| io::Error::last_os_error())
}

pub fn set_nonblocking(fd: &impl AsRawFd) -> io::Result<()> {
    let fd = fd.as_raw_fd();
    // SAFETY: `fd` is borrowed from a live owner for the call. F_GETFL takes no
    // third argument and does not change descriptor ownership.
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFL) };
    if flags == -1 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: the owner keeps `fd` open. F_SETFL takes the integer flag mask;
    // existing status flags are preserved and ownership is unchanged.
    if unsafe { libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK) } == -1 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::os::unix::net::UnixStream;

    #[test]
    fn poll_reports_only_the_ready_descriptor() {
        let (mut writer, reader) = UnixStream::pair().unwrap();
        let (_idle_writer, idle) = UnixStream::pair().unwrap();
        let mut fds = [PollFd::new(idle.as_raw_fd(), Interest::Read), PollFd::new(reader.as_raw_fd(), Interest::Read)];
        assert_eq!(poll(&mut fds, Duration::ZERO).unwrap(), 0);
        writer.write_all(b"x").unwrap();
        assert_eq!(poll(&mut fds, Duration::from_secs(1)).unwrap(), 1);
        assert!(!fds[0].is_ready());
        assert!(fds[1].is_ready());
    }

    #[test]
    fn poll_reports_hangup_and_write_readiness() {
        let (writer, reader) = UnixStream::pair().unwrap();
        let mut fds = [PollFd::new(writer.as_raw_fd(), Interest::Write)];
        assert_eq!(poll(&mut fds, Duration::from_millis(1)).unwrap(), 1);
        assert!(fds[0].is_ready());
        drop(writer);
        let mut fds = [PollFd::new(reader.as_raw_fd(), Interest::Read), PollFd::new(-1, Interest::Read)];
        assert_eq!(poll(&mut fds, Duration::from_secs(1)).unwrap(), 1);
        assert!(fds[0].is_ready());
        assert!(!fds[1].is_ready());
    }

    #[test]
    fn set_nonblocking_keeps_the_other_status_flags() {
        let (stream, _peer) = UnixStream::pair().unwrap();
        // SAFETY: the descriptor is live for the call; F_GETFL only reads the flags.
        let before = unsafe { libc::fcntl(stream.as_raw_fd(), libc::F_GETFL) };
        set_nonblocking(&stream).unwrap();
        // SAFETY: the descriptor is live for the call; F_GETFL only reads the flags.
        let after = unsafe { libc::fcntl(stream.as_raw_fd(), libc::F_GETFL) };
        assert_eq!(after, before | libc::O_NONBLOCK);
    }
}
