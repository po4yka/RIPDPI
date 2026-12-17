use super::{TcpFakeOrdering, TcpFlagOverrides};
use crate::OffsetExpr;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TcpHostFakePayload<'a> {
    pub midhost_offset: Option<OffsetExpr>,
    pub fake_host_template: Option<&'a str>,
    pub random_fake_host: bool,
    pub ordering: TcpFakeOrdering,
    pub fake_flags: TcpFlagOverrides,
    pub original_flags: TcpFlagOverrides,
}
