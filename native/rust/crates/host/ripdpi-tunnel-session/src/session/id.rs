#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct TunnelSessionId(i64);

impl TunnelSessionId {
    pub const fn from_i64(value: i64) -> Self {
        Self(value)
    }

    pub const fn as_i64(self) -> i64 {
        self.0
    }

    pub(crate) fn registry_key(self) -> Option<u64> {
        u64::try_from(self.0).ok().filter(|key| *key != 0)
    }
}
