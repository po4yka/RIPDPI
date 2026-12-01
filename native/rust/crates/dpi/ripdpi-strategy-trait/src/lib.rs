//! Shared strategy abstraction for RIPDPI desync backends.
//!
//! This crate is the **strategy contract** (L2). It defines [`DesyncStrategy`]
//! — implemented by every desync backend — and the [`StrategyContext`] /
//! [`DesyncPlan`] / [`DesyncAction`] types passed across it.
//!
//! Strategy crates advertise themselves through two `linkme` distributed
//! slices so the registry never needs a central match arm:
//!
//! - [`STRATEGY_STEP_REGISTRATIONS`] — the descriptor/factory platform: one
//!   [`StrategyStepRegistration`] per strategy step, pairing a static
//!   [`StrategyStepDescriptor`] with the [`StrategyStepFactory`] that builds
//!   it. This is the registration seam — adding a strategy is one entry here.
//! - [`STRATEGY_DESCRIPTOR_REGISTRATIONS`] — descriptor-only entries for
//!   planners (the `tcp_desync` chain planner) that are not config-step kinds.
//!
//! See `README.md` and `FEATURE_EXTENSION_GUIDE.md` §1 for how to add a
//! strategy and which central edits each registration path requires.

#![forbid(unsafe_code)]

use std::collections::HashMap;

/// Stable identifier for a transport flow.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct FlowId(pub u64);

/// Packet direction relative to the protected app.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum FlowDirection {
    /// Packet is leaving the protected app.
    #[default]
    Outbound,
    /// Packet is entering the protected app.
    Inbound,
}

/// Coarse runtime mode required by a strategy.
///
/// The variants are declared in ascending order, so the derived [`Ord`] is the
/// capability ordering: a context satisfies a strategy's tier when
/// `ctx.caps.tier >= strategy_required_tier`.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum CapabilityTier {
    /// Plain user-space proxy operations.
    #[default]
    Tier0,
    /// Socket option or packet send operation that may fail per device.
    Tier1,
    /// Root-helper-backed operation.
    Tier2,
    /// VPN/TUN packet-path operation.
    Tier3,
}

/// Runtime capability bit used by strategy descriptors and context checks.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum RuntimeCapability {
    /// Outbound TTL writes are available.
    TtlWrite,
    /// Raw TCP fake-packet sends are available.
    RawTcpFakeSend,
    /// Raw UDP fragmentation sends are available.
    RawUdpFragmentation,
    /// TCP replacement socket operations are available.
    ReplacementSocket,
    /// VPN socket protection is available.
    VpnProtect,
    /// Active VPN/TUN packet path is available.
    VpnMode,
    /// TCP window clamp socket option is available.
    TcpWindowClamp,
}

/// Read-only capability snapshot exposed to strategies.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Capabilities {
    /// Highest runtime tier available for the current execution path.
    pub tier: CapabilityTier,
    /// Fine-grained capabilities available for the current execution path.
    pub available: Vec<RuntimeCapability>,
}

impl Capabilities {
    /// Returns whether a fine-grained capability is available.
    pub fn has(&self, capability: RuntimeCapability) -> bool {
        self.available.contains(&capability)
    }
}

/// Per-connection state shared across strategy calls.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct ConnectionState {
    /// Number of packets observed for this strategy flow.
    pub packet_count: u64,
}

/// HTTP request or response dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct HttpDissect {
    /// Host header value when one was present.
    pub host: Option<String>,
    /// True when the payload is a request rather than a reply.
    pub is_request: bool,
}

/// TLS ClientHello or ServerHello dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct TlsDissect {
    /// SNI host value when one was present.
    pub sni: Option<String>,
    /// True when the payload is a ClientHello.
    pub is_client_hello: bool,
}

/// Plaintext handshake type from the first record of a complete DTLS datagram.
/// Both flags stay false for encrypted records.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct DtlsDissect {
    pub is_client_hello: bool,
    pub is_server_hello: bool,
}

/// QUIC Initial dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct QuicDissect {
    /// QUIC version encoded in the long header.
    pub version: Option<u32>,
}

/// WireGuard message dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct WireGuardDissect {
    /// WireGuard message type, when recognized.
    pub message_type: Option<u32>,
}

/// DHT packet dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct DhtDissect;

/// Stage of the Discord voice IP discovery exchange.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum DiscordDissect {
    #[default]
    Request,
    Response,
}

/// STUN packet dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StunDissect;

/// XMPP element observed at the head of the plaintext payload.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum XmppDissect {
    #[default]
    Stream,
    Features,
    StartTls,
    Proceed,
}

/// DNS query or response dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct DnsDissect {
    /// True when the packet is a DNS query.
    pub is_query: bool,
}

/// MTProto packet dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct MtprotoDissect;

/// BitTorrent handshake dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct BitTorrentDissect;

/// uTP BitTorrent handshake dissection metadata.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct UtpBitTorrentDissect;

/// Layer-7 protocol classification aligned with zapret2 `t_l7proto`.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub enum L7Protocol {
    /// Wildcard selector for any protocol.
    Any,
    /// Protocol was not recognized.
    #[default]
    Unknown,
    /// Protocol was recognized but intentionally not narrowed.
    Known,
    /// HTTP request or response.
    Http(HttpDissect),
    /// TLS handshake or record.
    Tls(TlsDissect),
    /// DTLS handshake or record.
    Dtls(DtlsDissect),
    /// QUIC Initial packet.
    Quic(QuicDissect),
    /// WireGuard packet.
    WireGuard(WireGuardDissect),
    /// DHT packet.
    Dht(DhtDissect),
    /// Discord IP discovery packet.
    Discord(DiscordDissect),
    /// STUN packet.
    Stun(StunDissect),
    /// XMPP stream packet.
    Xmpp(XmppDissect),
    /// DNS query or response.
    Dns(DnsDissect),
    /// MTProto packet.
    Mtproto(MtprotoDissect),
    /// BitTorrent handshake.
    BitTorrent(BitTorrentDissect),
    /// uTP BitTorrent handshake.
    UtpBitTorrent(UtpBitTorrentDissect),
}

/// Named payload marker aligned with zapret2 `t_marker`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum MarkerName {
    /// Absolute payload offset.
    Absolute,
    /// Start of HTTP Host or TLS SNI host.
    Host,
    /// End of HTTP Host or TLS SNI host.
    HostEnd,
    /// Start of the second-level domain.
    HostSld,
    /// Middle of the second-level domain.
    HostMidSld,
    /// End of the second-level domain.
    HostEndSld,
    /// HTTP method offset.
    HttpMethod,
    /// TLS extension-length field offset.
    ExtLen,
    /// TLS SNI extension offset.
    SniExt,
    /// Generic payload data offset used by config strategies.
    Data,
    /// End of payload.
    End,
}

/// Parsed packet and marker tree provided to strategies.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Dissect {
    /// Classified layer-7 protocol.
    pub proto: L7Protocol,
    /// Source transport port.
    pub src_port: u16,
    /// Destination transport port.
    pub dst_port: u16,
    /// True when the packet came from an IPv6 flow.
    pub is_ipv6: bool,
    /// Transport when the backend knows it: `Some(true)` UDP, `Some(false)` TCP.
    pub is_udp: Option<bool>,
    /// Current effective outbound TCP socket MSS, when measured by the backend.
    pub tcp_mss: Option<u16>,
    /// Resolved marker offsets in the payload.
    pub markers: HashMap<MarkerName, usize>,
}

/// Strategy execution context passed to all backends.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StrategyContext<'a> {
    /// Parsed protocol and marker data.
    pub dissect: &'a Dissect,
    /// Per-connection state snapshot.
    pub conn: &'a ConnectionState,
    /// Runtime capabilities available to the strategy.
    pub caps: &'a Capabilities,
    /// Stable flow identifier.
    pub flow_id: FlowId,
    /// Raw packet or stream payload.
    pub payload: &'a [u8],
    /// Packet direction relative to the protected app.
    pub direction: FlowDirection,
}

/// Strategy action planned by a backend.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum DesyncAction {
    /// Write bytes to the outbound stream.
    Write(Vec<u8>),
    /// Send raw bytes through a VPN-protected socket.
    RawSend(Vec<u8>),
    /// Send a fake TCP payload using the runtime's fake-packet path.
    WriteFake {
        /// Optional TTL to use for the fake packet.
        ttl: Option<u8>,
        /// Optional zapret-compatible SNI generation mode.
        sni_mode: Option<String>,
        /// Optional payload source path supplied by the script/config.
        payload_file: Option<String>,
    },
    /// Send a TCP urgent/OOB byte after an optional prefix.
    WriteUrgent {
        /// Bytes written before the urgent byte.
        prefix: Vec<u8>,
        /// TCP urgent byte.
        urgent_byte: u8,
    },
    /// Send a fake TCP RST packet.
    SendFakeRst {
        /// Optional TTL to use for the fake RST packet.
        ttl: Option<u8>,
    },
    /// Falsify the UDP length field by the given delta.
    UdpLen {
        /// Signed length delta.
        delta: i16,
    },
    /// Split a payload at an offset.
    Split { offset: usize, disorder: bool },
    /// Set the socket TTL.
    SetTtl(u8),
    /// Restore the default socket TTL.
    RestoreDefaultTtl,
    /// Set the TCP window clamp.
    SetWindowClamp(u32),
}

/// Mutable desync plan populated by a strategy.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct DesyncPlan {
    /// Planned packet or socket actions.
    pub actions: Vec<DesyncAction>,
    /// Verdict requested by the strategy.
    pub verdict: StrategyVerdict,
}

/// Strategy-level verdict for the current flow.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum StrategyVerdict {
    /// Apply the actions collected in the plan.
    #[default]
    Apply,
    /// Let the connection proceed without desync.
    FallbackPlain,
    /// Drop the packet or connection.
    Drop,
}

/// Public metadata advertised by a strategy.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StrategyDescriptor {
    /// Stable strategy identifier.
    pub id: String,
    /// Human-readable strategy label.
    pub label: String,
    /// Supported layer-7 protocol families.
    pub supported_protocols: Vec<L7Protocol>,
    /// Required coarse capability tier.
    pub required_tier: CapabilityTier,
    /// Required fine-grained capabilities.
    pub required_capabilities: Vec<RuntimeCapability>,
}

/// Error returned by strategy matching or planning.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum StrategyError {
    /// Strategy configuration was invalid.
    InvalidConfig(String),
    /// Strategy script failed to load.
    ScriptLoad(String),
    /// Strategy script returned a Lua type error.
    LuaTypeError(String),
    /// Strategy execution failed.
    Execution(String),
    /// Required runtime capability was not available.
    CapabilityUnavailable(RuntimeCapability),
}

/// Whether a strategy handled the current flow or declined it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StrategyPlanOutcome {
    /// The strategy handled the flow, including an intentional no-op.
    Applied,
    /// The strategy did not handle the flow; the registry may try the next step.
    Skipped,
}

/// Common interface implemented by Rust-native, config, and Lua strategies.
pub trait DesyncStrategy: Send + Sync {
    /// Returns the stable strategy identifier.
    fn id(&self) -> &str;

    /// Returns whether this strategy applies to the context.
    fn matches(&self, ctx: &StrategyContext<'_>) -> bool;

    /// Plans a handled step or reports that the current packet was skipped.
    fn plan(&self, ctx: &StrategyContext<'_>, plan: &mut DesyncPlan) -> Result<StrategyPlanOutcome, StrategyError>;

    /// Releases state held for a completed flow. Stateless strategies use the default.
    fn close_flow(&self, _flow_id: FlowId) -> Result<(), StrategyError> {
        Ok(())
    }

    /// Reports whether this strategy owns state for a flow.
    fn has_flow(&self, _flow_id: FlowId) -> bool {
        false
    }

    /// Returns public strategy metadata.
    fn describe(&self) -> StrategyDescriptor;
}

/// Parameters extracted from a parsed strategy config step.
///
/// This is the [`StrategyStepFactory::Configured`] input — a schema-neutral
/// parameter bag, deliberately decoupled from `ripdpi-strategy-config`'s
/// `StrategyStep` so a `ripdpi-strategy-*` crate can contribute a configured
/// factory without depending on the file-schema crate. The registry fills it
/// from a parsed `StrategyStep`.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StrategyStepParams {
    /// Marker / position expression (`pos`).
    pub pos: Option<String>,
    /// Disorder flag.
    pub disorder: bool,
    /// TTL value for fake-packet techniques.
    pub ttl: Option<u8>,
    /// zapret-compatible SNI generation mode.
    pub sni_mode: Option<String>,
    /// Signed length delta (UDP length falsification).
    pub delta: Option<i32>,
    /// Generic unsigned value parameter.
    pub value: Option<u32>,
    /// Window size parameter.
    pub size: Option<u32>,
    /// Window scale parameter.
    pub scale: Option<u8>,
    /// IPv6 extension-header type token.
    pub ext_type: Option<String>,
    /// Lua strategy function name.
    pub function: Option<String>,
    /// Lua strategy script paths.
    pub script_paths: Vec<String>,
    /// Whether the original packet is forwarded alongside the strategy output.
    pub forward_original: Option<bool>,
}

/// How the registry builds a registered strategy step.
#[derive(Clone, Copy)]
pub enum StrategyStepFactory {
    /// Stateless default — a zero-argument builder. The step ignores any
    /// per-profile parameters.
    Stateless(fn() -> Box<dyn DesyncStrategy>),
    /// Parameterized — built from the parsed config step's
    /// [`StrategyStepParams`]. Called with the defaults when the step is
    /// registered as a bare built-in technique.
    Configured(fn(&StrategyStepParams) -> Box<dyn DesyncStrategy>),
    /// Descriptor-only — the step kind is known and carries metadata, but has
    /// no implementation yet. The registry registers a placeholder whose
    /// `plan` fails, so an `OnFail::Next` chain skips past it.
    Unimplemented,
}

/// Static, step-kind-keyed metadata for one strategy step — the descriptor
/// half of a [`StrategyStepRegistration`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct StrategyStepDescriptor {
    /// Stable strategy / step-kind identifier — the registry ID a parsed
    /// config step resolves to. A config wire contract; never renamed.
    pub id: &'static str,
    /// Human-readable label for diagnostics and inventory surfaces.
    pub label: &'static str,
    /// Accepted config aliases — every YAML/TOML `type:` spelling other than
    /// [`id`](Self::id) that resolves to this step.
    pub aliases: &'static [&'static str],
    /// Required coarse capability tier.
    pub required_tier: CapabilityTier,
    /// Required fine-grained runtime capabilities.
    pub required_capabilities: &'static [RuntimeCapability],
    /// Whether the step consumes per-profile parameters from its config step.
    pub needs_parameters: bool,
    /// Human-readable hint describing the accepted parameters (empty when
    /// [`needs_parameters`](Self::needs_parameters) is `false`).
    pub parameter_schema: &'static str,
}

/// One strategy step's complete registration — its [`StrategyStepDescriptor`]
/// merged with the [`StrategyStepFactory`] that builds it.
///
/// Adding a strategy is one entry in [`STRATEGY_STEP_REGISTRATIONS`]: the
/// registry resolves the descriptor and the factory from this single row, with
/// no central match arm.
#[derive(Clone, Copy)]
pub struct StrategyStepRegistration {
    /// Static step-kind metadata.
    pub descriptor: StrategyStepDescriptor,
    /// How the registry builds this step.
    pub factory: StrategyStepFactory,
}

/// Link-time descriptor for planners that cannot be built without runtime
/// configuration, but should still be visible to diagnostics and inventory
/// checks (the `tcp_desync` chain planner).
#[derive(Clone, Copy)]
pub struct StrategyDescriptorRegistration {
    /// Stable strategy identifier.
    pub id: &'static str,
    /// Builds public metadata for the strategy family.
    pub describe: fn() -> StrategyDescriptor,
}

/// Strategy step registrations contributed by linked strategy crates.
#[linkme::distributed_slice]
pub static STRATEGY_STEP_REGISTRATIONS: [StrategyStepRegistration] = [..];

/// Descriptor-only registrations contributed by linked strategy crates.
#[linkme::distributed_slice]
pub static STRATEGY_DESCRIPTOR_REGISTRATIONS: [StrategyDescriptorRegistration] = [..];
