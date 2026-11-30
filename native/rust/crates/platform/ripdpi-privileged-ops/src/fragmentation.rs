#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android", test)))]
mod identification;
#[cfg(all(feature = "privileged-packets", any(any(target_os = "linux", target_os = "android"), test)))]
pub(crate) mod preflight;

use std::io;

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub(crate) use identification::reserve_fragment_identification;

/// Error from a fragment or fake-RST operation, with its delivery and socket-state boundary.
#[derive(Debug)]
pub struct IpFragmentSendError {
    pub source: io::Error,
    /// True if original payload may have left or TCP repair state could not be restored.
    pub payload_commit_uncertain: bool,
}

impl IpFragmentSendError {
    /// Returns an OS error retained inside a normalized or contextual error.
    pub fn raw_os_error(&self) -> Option<i32> {
        let mut current: &(dyn std::error::Error + 'static) = &self.source;
        // A custom error can form a source cycle.
        for _ in 0..8 {
            if let Some(error) = current.downcast_ref::<io::Error>() {
                if let Some(errno) = error.raw_os_error() {
                    return Some(errno);
                }
                if let Some(inner) = error.get_ref() {
                    current = inner;
                    continue;
                }
            }
            current = current.source()?;
        }
        None
    }
}

impl std::fmt::Display for IpFragmentSendError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        self.source.fmt(formatter)
    }
}

impl std::error::Error for IpFragmentSendError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        Some(&self.source)
    }
}

pub(crate) fn fragment_send_error(mut source: io::Error, payload_commit_uncertain: bool) -> io::Error {
    if let Some(phase) = source.get_mut().and_then(|inner| inner.downcast_mut::<IpFragmentSendError>()) {
        phase.payload_commit_uncertain |= payload_commit_uncertain;
        return source;
    }
    io::Error::new(source.kind(), IpFragmentSendError { source, payload_commit_uncertain })
}

#[cfg(any(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")), test))]
pub(crate) fn finish_fragment_send(operation: io::Result<()>, restoration: io::Result<()>) -> io::Result<()> {
    match restoration {
        Ok(()) => operation,
        Err(error) => Err(fragment_send_error(error, true)),
    }
}

#[cfg(test)]
mod tests {
    use super::{IpFragmentSendError, finish_fragment_send, fragment_send_error};

    #[test]
    fn repair_restoration_failure_prevents_safe_fallback() {
        let operation = Err(fragment_send_error(std::io::Error::from(std::io::ErrorKind::WouldBlock), false));
        let error = finish_fragment_send(operation, Err(std::io::Error::from_raw_os_error(libc::EIO)))
            .expect_err("restoration failed");
        let phase = error.get_ref().unwrap().downcast_ref::<IpFragmentSendError>().unwrap();
        assert!(phase.payload_commit_uncertain);
        assert_eq!(phase.source.raw_os_error(), Some(libc::EIO));
    }

    #[test]
    fn fragment_error_finds_errno_inside_a_normalized_capability_failure() {
        let phase = IpFragmentSendError {
            source: std::io::Error::new(
                std::io::ErrorKind::Unsupported,
                std::io::Error::from_raw_os_error(libc::EPERM),
            ),
            payload_commit_uncertain: false,
        };
        assert_eq!(phase.source.kind(), std::io::ErrorKind::Unsupported);
        assert_eq!(phase.raw_os_error(), Some(libc::EPERM));
    }

    #[test]
    fn fragment_error_never_loses_errno_or_downgrades_uncertainty() {
        let error = fragment_send_error(std::io::Error::from_raw_os_error(libc::EIO), false);
        let error = fragment_send_error(error, true);
        let error = fragment_send_error(error, false);
        let phase = error.get_ref().unwrap().downcast_ref::<IpFragmentSendError>().unwrap();
        assert!(phase.payload_commit_uncertain);
        assert_eq!(phase.source.raw_os_error(), Some(libc::EIO));
    }
}
