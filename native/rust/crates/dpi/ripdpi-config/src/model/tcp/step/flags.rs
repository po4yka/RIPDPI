#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct TcpFlagOverrides {
    pub set: Option<u16>,
    pub unset: Option<u16>,
}

impl TcpFlagOverrides {
    pub(crate) const fn disabled() -> Self {
        Self { set: None, unset: None }
    }
}
