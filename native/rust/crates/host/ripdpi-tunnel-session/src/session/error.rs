#[derive(Debug, PartialEq, Eq)]
pub enum SessionError {
    InvalidArgument(String),
    IllegalState(String),
    Io(String),
    Runtime(String),
}

impl SessionError {
    pub(crate) fn invalid_argument(message: impl Into<String>) -> Self {
        Self::InvalidArgument(message.into())
    }

    pub(crate) fn illegal_state(message: impl Into<String>) -> Self {
        Self::IllegalState(message.into())
    }

    pub(crate) fn io(message: impl Into<String>) -> Self {
        Self::Io(message.into())
    }
}
