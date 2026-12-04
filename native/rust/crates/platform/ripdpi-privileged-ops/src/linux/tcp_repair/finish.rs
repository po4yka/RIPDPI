use std::io;
use std::os::fd::RawFd;

use super::sockopt::{TCP_NO_QUEUE, disable_tcp_repair, set_tcp_repair_queue};

#[derive(Debug)]
struct TcpRepairRestoreError {
    operation: Option<io::Error>,
    restoration: io::Error,
}

impl std::fmt::Display for TcpRepairRestoreError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "TCP_REPAIR restoration failed: {}", self.restoration)?;
        if let Some(operation) = &self.operation {
            write!(formatter, "; TCP send failed: {operation}")?;
        }
        Ok(())
    }
}

impl std::error::Error for TcpRepairRestoreError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        Some(self.operation.as_ref().unwrap_or(&self.restoration))
    }
}

pub(crate) fn leave_tcp_repair(fd: RawFd) -> io::Result<()> {
    let queue_restoration = set_tcp_repair_queue(fd, TCP_NO_QUEUE);
    let repair_restoration = disable_tcp_repair(fd);
    queue_restoration.and(repair_restoration)
}

pub(crate) fn finish_tcp_repair(fd: RawFd, operation: io::Result<()>) -> io::Result<()> {
    let _ = set_tcp_repair_queue(fd, TCP_NO_QUEUE);
    with_restoration(operation, disable_tcp_repair(fd))
}

pub(crate) fn with_restoration(operation: io::Result<()>, repair_restoration: io::Result<()>) -> io::Result<()> {
    match repair_restoration {
        Ok(()) => operation,
        Err(restoration) => Err(io::Error::other(TcpRepairRestoreError { operation: operation.err(), restoration })),
    }
}

#[cfg(test)]
mod tests {
    use super::with_restoration;

    #[test]
    fn tcp_send_restoration_failure_is_terminal_and_keeps_original_error() {
        let error = with_restoration(
            Err(std::io::Error::new(std::io::ErrorKind::Unsupported, "raw preflight unavailable")),
            Err(std::io::Error::new(std::io::ErrorKind::PermissionDenied, "repair off denied")),
        )
        .expect_err("uncertain repair state must prevent fallback");
        assert_eq!(error.kind(), std::io::ErrorKind::Other);
        assert!(error.to_string().contains("repair off denied"));
        assert!(error.to_string().contains("raw preflight unavailable"));
        assert_eq!(
            std::error::Error::source(&error).expect("original operation error").to_string(),
            "raw preflight unavailable"
        );
    }

    #[test]
    fn tcp_send_restoration_success_preserves_preflight_kind() {
        let error = with_restoration(Err(std::io::Error::from(std::io::ErrorKind::WouldBlock)), Ok(()))
            .expect_err("preflight refused");
        assert_eq!(error.kind(), std::io::ErrorKind::WouldBlock);
        assert!(with_restoration(Ok(()), Ok(())).is_ok());
    }

    #[test]
    fn successful_tcp_send_still_reports_restoration_failure() {
        let error = with_restoration(
            Ok(()),
            Err(std::io::Error::new(std::io::ErrorKind::PermissionDenied, "repair off denied")),
        )
        .expect_err("sent payload cannot hide failed repair restoration");
        assert_eq!(error.kind(), std::io::ErrorKind::Other);
        assert!(error.to_string().contains("repair off denied"));
        assert_eq!(std::error::Error::source(&error).expect("restoration error").to_string(), "repair off denied");
    }
}
