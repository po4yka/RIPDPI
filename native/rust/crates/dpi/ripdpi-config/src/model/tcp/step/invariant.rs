use std::fmt;

use crate::TcpChainStepKind;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TcpStepPayloadInvariantError {
    kind: TcpChainStepKind,
    field: &'static str,
}

#[non_exhaustive]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TcpPayloadField {
    HostFake,
    FakeOrdering,
    FakeTcpFlags,
    OriginalTcpFlags,
    SeqOverlap,
    Fragmentation,
    Ipv6Fragmentation,
}

impl TcpPayloadField {
    const fn label(self) -> &'static str {
        match self {
            Self::HostFake => "hostfake",
            Self::FakeOrdering => "fake ordering",
            Self::FakeTcpFlags => "fake TCP flags",
            Self::OriginalTcpFlags => "original TCP flags",
            Self::SeqOverlap => "sequence-overlap",
            Self::Fragmentation => "fragmentation",
            Self::Ipv6Fragmentation => "IPv6 fragmentation",
        }
    }
}

impl TcpPayloadField {
    pub fn check_for(self, kind: TcpChainStepKind) -> Result<(), TcpStepPayloadInvariantError> {
        let accepted = match self {
            Self::HostFake => matches!(kind, TcpChainStepKind::HostFake),
            Self::FakeOrdering => kind.supports_fake_ordering(),
            Self::FakeTcpFlags => kind.supports_fake_tcp_flags(),
            Self::OriginalTcpFlags => kind.supports_orig_tcp_flags(),
            Self::SeqOverlap => matches!(kind, TcpChainStepKind::SeqOverlap),
            Self::Fragmentation => matches!(kind, TcpChainStepKind::TlsRandRec | TcpChainStepKind::IpFrag2),
            Self::Ipv6Fragmentation => matches!(kind, TcpChainStepKind::IpFrag2),
        };
        if accepted { Ok(()) } else { Err(TcpStepPayloadInvariantError { kind, field: self.label() }) }
    }
}

impl TcpStepPayloadInvariantError {
    pub const fn kind(&self) -> TcpChainStepKind {
        self.kind
    }

    pub const fn field(&self) -> &'static str {
        self.field
    }
}

impl fmt::Display for TcpStepPayloadInvariantError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(formatter, "{:?} must not declare {} payload fields", self.kind, self.field)
    }
}

impl std::error::Error for TcpStepPayloadInvariantError {}
