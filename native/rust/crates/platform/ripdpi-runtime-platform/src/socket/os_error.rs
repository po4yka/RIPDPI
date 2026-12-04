use std::io;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum OsError {
    AccessDenied,
    BadAddress,
    BadDescriptor,
    ConnectionRefused,
    HostUnreachable,
    InProgress,
    InvalidArgument,
    MessageTooLong,
    NetworkUnreachable,
    NoBufferSpace,
    NoMemory,
    NotSocket,
    OperationNotSupported,
    PermissionDenied,
    ProtocolOptionUnavailable,
    ReadOnlyFileSystem,
}

const ALL: [OsError; 16] = [
    OsError::AccessDenied,
    OsError::BadAddress,
    OsError::BadDescriptor,
    OsError::ConnectionRefused,
    OsError::HostUnreachable,
    OsError::InProgress,
    OsError::InvalidArgument,
    OsError::MessageTooLong,
    OsError::NetworkUnreachable,
    OsError::NoBufferSpace,
    OsError::NoMemory,
    OsError::NotSocket,
    OsError::OperationNotSupported,
    OsError::PermissionDenied,
    OsError::ProtocolOptionUnavailable,
    OsError::ReadOnlyFileSystem,
];

impl OsError {
    pub fn of(error: &io::Error) -> Option<Self> {
        let code = error.raw_os_error()?;
        ALL.into_iter().find(|kind| kind.code() == code)
    }

    const fn code(self) -> i32 {
        match self {
            Self::AccessDenied => libc::EACCES,
            Self::BadAddress => libc::EFAULT,
            Self::BadDescriptor => libc::EBADF,
            Self::ConnectionRefused => libc::ECONNREFUSED,
            Self::HostUnreachable => libc::EHOSTUNREACH,
            Self::InProgress => libc::EINPROGRESS,
            Self::InvalidArgument => libc::EINVAL,
            Self::MessageTooLong => libc::EMSGSIZE,
            Self::NetworkUnreachable => libc::ENETUNREACH,
            Self::NoBufferSpace => libc::ENOBUFS,
            Self::NoMemory => libc::ENOMEM,
            Self::NotSocket => libc::ENOTSOCK,
            Self::OperationNotSupported => libc::EOPNOTSUPP,
            Self::PermissionDenied => libc::EPERM,
            Self::ProtocolOptionUnavailable => libc::ENOPROTOOPT,
            Self::ReadOnlyFileSystem => libc::EROFS,
        }
    }
}

impl From<OsError> for io::Error {
    fn from(kind: OsError) -> Self {
        Self::from_raw_os_error(kind.code())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_kind_round_trips_through_its_os_error() {
        for kind in ALL {
            assert_eq!(OsError::of(&io::Error::from(kind)), Some(kind));
        }
    }

    #[test]
    fn errors_outside_the_port_have_no_kind() {
        assert_eq!(OsError::of(&io::Error::from_raw_os_error(libc::EPIPE)), None);
        assert_eq!(OsError::of(&io::Error::from_raw_os_error(libc::ECONNRESET)), None);
        assert_eq!(OsError::of(&io::Error::new(io::ErrorKind::InvalidInput, "no errno")), None);
    }

    #[test]
    fn kinds_keep_the_errno_of_the_host() {
        assert_eq!(io::Error::from(OsError::ReadOnlyFileSystem).raw_os_error(), Some(libc::EROFS));
        assert_eq!(io::Error::from(OsError::MessageTooLong).raw_os_error(), Some(libc::EMSGSIZE));
        assert_eq!(OsError::of(&io::Error::from_raw_os_error(libc::EROFS)), Some(OsError::ReadOnlyFileSystem));
    }
}
