use std::fmt;

use super::{TcpFakeOrdering, TcpFlagOverrides, TcpIpv6ExtensionPayload};
use crate::{TcpChainStep, TcpChainStepKind};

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

impl TcpChainStep {
    pub fn validate_payload_family(&self) -> Result<(), TcpStepPayloadInvariantError> {
        let kind = self.kind();
        if self.fake_ordering() != TcpFakeOrdering::before_each_duplicate() {
            TcpPayloadField::FakeOrdering.check_for(kind)?;
        }
        if self.fake_flag_overrides() != TcpFlagOverrides::disabled() {
            TcpPayloadField::FakeTcpFlags.check_for(kind)?;
        }
        if self.original_flag_overrides() != TcpFlagOverrides::disabled() {
            TcpPayloadField::OriginalTcpFlags.check_for(kind)?;
        }
        if self.seq_overlap_storage_active() {
            TcpPayloadField::SeqOverlap.check_for(kind)?;
        }
        if self.hostfake_storage_active() {
            TcpPayloadField::HostFake.check_for(kind)?;
        }
        if self.fragment_storage_active() {
            TcpPayloadField::Fragmentation.check_for(kind)?;
        }
        if self.ipv6_extension_payload() != TcpIpv6ExtensionPayload::default() {
            TcpPayloadField::Ipv6Fragmentation.check_for(kind)?;
        }
        Ok(())
    }
}
