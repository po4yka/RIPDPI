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

impl TcpChainStepKind {
    pub fn check_payload_field(self, field: TcpPayloadField) -> Result<(), TcpStepPayloadInvariantError> {
        let accepted = match field {
            TcpPayloadField::HostFake => matches!(self, Self::HostFake),
            TcpPayloadField::FakeOrdering => self.supports_fake_ordering(),
            TcpPayloadField::FakeTcpFlags => self.supports_fake_tcp_flags(),
            TcpPayloadField::OriginalTcpFlags => self.supports_orig_tcp_flags(),
            TcpPayloadField::SeqOverlap => matches!(self, Self::SeqOverlap),
            TcpPayloadField::Fragmentation => matches!(self, Self::TlsRandRec | Self::IpFrag2),
            TcpPayloadField::Ipv6Fragmentation => matches!(self, Self::IpFrag2),
        };
        if accepted { Ok(()) } else { Err(TcpStepPayloadInvariantError { kind: self, field: field.label() }) }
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
            kind.check_payload_field(TcpPayloadField::FakeOrdering)?;
        }
        if self.fake_flag_overrides() != TcpFlagOverrides::disabled() {
            kind.check_payload_field(TcpPayloadField::FakeTcpFlags)?;
        }
        if self.original_flag_overrides() != TcpFlagOverrides::disabled() {
            kind.check_payload_field(TcpPayloadField::OriginalTcpFlags)?;
        }
        if self.seq_overlap_storage_active() {
            kind.check_payload_field(TcpPayloadField::SeqOverlap)?;
        }
        if self.hostfake_storage_active() {
            kind.check_payload_field(TcpPayloadField::HostFake)?;
        }
        if self.fragment_storage_active() {
            kind.check_payload_field(TcpPayloadField::Fragmentation)?;
        }
        if self.ipv6_extension_payload() != TcpIpv6ExtensionPayload::default() {
            kind.check_payload_field(TcpPayloadField::Ipv6Fragmentation)?;
        }
        Ok(())
    }
}
