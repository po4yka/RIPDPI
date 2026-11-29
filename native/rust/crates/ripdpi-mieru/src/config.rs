use std::fmt;
use std::time::Duration;

use crate::error::{MieruError, Result};

/// Longest username upstream accepts (`apis/constant/user.go` `MaxUserNameLen`).
const MAX_USERNAME_LEN: usize = 64;
/// The lowest MTU Mieru accepts for its custom UDP/TCP transport.
const MIN_MTU: u16 = 1280;
/// The highest MTU Mieru accepts for its custom UDP/TCP transport.
const MAX_MTU: u16 = 1500;

/// Streams one multiplexed carrier admits. `ripdpi-relay-core` derives the relay
/// pool's lease cap from [`MieruMux::max_concurrent_streams`] and tests that it
/// covers every admitted SOCKS session.
pub const CARRIER_STREAM_LIMIT: usize = 256;

/// Volume limits after which a pooled multiplexed carrier is retired: it takes
/// no new streams, new streams go to a fresh carrier, and open streams drain.
/// Mieru rotates underlays by traffic volume; each limit applies on its own.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CarrierRotation {
    /// Stream bytes, both directions, moved over the carrier.
    pub max_bytes: u64,
    /// Streams opened on the carrier over its lifetime.
    pub max_streams: u64,
    /// Time since the carrier was dialed.
    pub max_age: Duration,
}

/// The Mieru transport protocol.
///
/// Mieru tunnels traffic over either a custom TCP or a custom UDP carrier; both
/// apply the same replay-resistant handshake on top.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MieruProtocol {
    Tcp,
    Udp,
}

impl MieruProtocol {
    /// Parse a Mieru `protocol` token, accepting only `tcp` and `udp`.
    pub fn parse(value: &str) -> Result<Self> {
        match value {
            "tcp" => Ok(Self::Tcp),
            "udp" => Ok(Self::Udp),
            other => Err(MieruError::UnsupportedProtocol(other.to_string())),
        }
    }

    /// The canonical wire token for this protocol.
    #[must_use]
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Tcp => "tcp",
            Self::Udp => "udp",
        }
    }
}

/// The Mieru multiplexing level.
///
/// Mieru can multiplex relayed streams over a shared session; the level trades
/// connection reuse against per-stream isolation. `Off` keeps one session per
/// relayed target.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MieruMux {
    Off,
    Low,
    Middle,
    High,
}

impl MieruMux {
    /// Parse a Mieru `multiplexing` token, accepting only `off`, `low`,
    /// `middle` and `high`.
    pub fn parse(value: &str) -> Result<Self> {
        match value {
            "off" => Ok(Self::Off),
            "low" => Ok(Self::Low),
            "middle" => Ok(Self::Middle),
            "high" => Ok(Self::High),
            other => Err(MieruError::UnsupportedMultiplexing(other.to_string())),
        }
    }

    /// The canonical wire token for this multiplexing level.
    #[must_use]
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::Low => "low",
            Self::Middle => "middle",
            Self::High => "high",
        }
    }

    /// Whether this level reuses one carrier connection for many relayed streams.
    /// `Off` opens a fresh carrier per stream (no reuse).
    #[must_use]
    pub fn is_multiplexed(self) -> bool {
        !matches!(self, Self::Off)
    }

    /// Maximum number of concurrent logical streams carried over a single
    /// multiplexed carrier connection.
    ///
    /// Upstream `enfein/mieru` has no per-underlay stream ceiling: its levels
    /// pick how many underlays to reuse and when to rotate them by traffic
    /// volume (`pkg/protocol/mux.go`). RIPDPI's relay pool caches one carrier per
    /// backend and admits up to [`CARRIER_STREAM_LIMIT`] leases on it, so every
    /// multiplexed level admits that many streams; a lower ceiling would make
    /// stream N+1 wait forever. `Off` opens a fresh carrier per stream. The
    /// levels differ in how long a carrier lives: see [`Self::carrier_rotation`].
    #[must_use]
    pub fn max_concurrent_streams(self) -> usize {
        match self {
            Self::Off => 1,
            Self::Low | Self::Middle | Self::High => CARRIER_STREAM_LIMIT,
        }
    }

    /// When the pool retires a carrier at this level, or `None` for `Off`, which
    /// never shares one. A higher level multiplexes more, so it keeps a carrier
    /// longer; every limit stays far below a long-lived single connection, so
    /// a per-connection volume or packet counter on the path cuts a carrier
    /// only after it was already replaced. Operator-chosen RIPDPI limits:
    /// upstream publishes no thresholds for them.
    #[must_use]
    pub fn carrier_rotation(self) -> Option<CarrierRotation> {
        const MIB: u64 = 1024 * 1024;
        let (max_bytes, max_streams, minutes) = match self {
            Self::Off => return None,
            Self::Low => (16 * MIB, 64, 5),
            Self::Middle => (64 * MIB, 128, 15),
            Self::High => (256 * MIB, CARRIER_STREAM_LIMIT as u64, 30),
        };
        Some(CarrierRotation { max_bytes, max_streams, max_age: Duration::from_secs(minutes * 60) })
    }
}

/// A validated Mieru outbound configuration.
///
/// The [`fmt::Debug`] implementation is hand-written so the `password` (a stable
/// account secret) never lands in logs, telemetry, or goldens. The `username`
/// is not a secret and stays visible.
#[derive(Clone)]
pub struct MieruConfig {
    pub server: String,
    pub port: u16,
    pub username: String,
    pub password: String,
    pub protocol: MieruProtocol,
    pub multiplexing: MieruMux,
    pub mtu: u16,
    pub handshake_no_wait: bool,
    pub traffic_pattern: Option<crate::MieruTrafficPattern>,
}

impl MieruConfig {
    /// Validate this configuration without driving any network I/O.
    ///
    /// Checks the port range, the non-empty username / password invariants, and
    /// the MTU bounds. The `protocol` and `multiplexing` knobs are validated at
    /// construction time by [`MieruProtocol::parse`] and [`MieruMux::parse`];
    /// they are constrained by type here.
    pub fn validate(&self) -> Result<()> {
        if self.port == 0 {
            return Err(MieruError::InvalidPort);
        }
        if self.server.trim().is_empty() {
            return Err(MieruError::EmptyServer);
        }
        if self.username.is_empty() {
            return Err(MieruError::EmptyUsername);
        }
        if self.username.len() > MAX_USERNAME_LEN {
            return Err(MieruError::UsernameTooLong);
        }
        if self.password.is_empty() {
            return Err(MieruError::EmptyPassword);
        }
        if !(MIN_MTU..=MAX_MTU).contains(&self.mtu) {
            return Err(MieruError::InvalidMtu);
        }
        if let Some(pattern) = &self.traffic_pattern {
            pattern.validate()?;
        }
        Ok(())
    }
}

impl fmt::Debug for MieruConfig {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("MieruConfig")
            .field("server", &self.server)
            .field("port", &self.port)
            .field("username", &self.username)
            .field("password", &"<redacted>")
            .field("protocol", &self.protocol)
            .field("multiplexing", &self.multiplexing)
            .field("mtu", &self.mtu)
            .field("handshake_no_wait", &self.handshake_no_wait)
            .field("traffic_pattern", &self.traffic_pattern)
            .finish()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn valid_config() -> MieruConfig {
        MieruConfig {
            server: "mieru.example".to_string(),
            port: 443,
            username: "alice".to_string(),
            password: "correct-horse".to_string(),
            protocol: MieruProtocol::Tcp,
            multiplexing: MieruMux::Middle,
            mtu: 1400,
            handshake_no_wait: false,
            traffic_pattern: None,
        }
    }

    #[test]
    fn multiplexed_levels_rotate_carriers_by_volume_and_off_never_shares_one() {
        assert_eq!(MieruMux::Off.carrier_rotation(), None);
        let limits: Vec<CarrierRotation> = [MieruMux::Low, MieruMux::Middle, MieruMux::High]
            .map(|level| level.carrier_rotation().expect("rotation"))
            .to_vec();
        for pair in limits.windows(2) {
            assert!(pair[0].max_bytes < pair[1].max_bytes, "higher levels keep a carrier longer");
            assert!(pair[0].max_streams < pair[1].max_streams);
            assert!(pair[0].max_age < pair[1].max_age);
        }
        assert!(
            limits.iter().all(|limit| limit.max_streams <= CARRIER_STREAM_LIMIT as u64),
            "rotation must not outlast the stream budget of a carrier"
        );
    }

    #[test]
    fn valid_config_validates() {
        assert!(valid_config().validate().is_ok());
    }

    #[test]
    fn empty_username_is_rejected() {
        let mut config = valid_config();
        config.username = String::new();
        assert!(matches!(config.validate(), Err(MieruError::EmptyUsername)));
    }

    #[test]
    fn empty_password_is_rejected() {
        let mut config = valid_config();
        config.password = String::new();
        assert!(matches!(config.validate(), Err(MieruError::EmptyPassword)));
    }

    #[test]
    fn zero_port_is_rejected() {
        let mut config = valid_config();
        config.port = 0;
        assert!(matches!(config.validate(), Err(MieruError::InvalidPort)));
    }

    #[test]
    fn out_of_range_mtu_is_rejected() {
        let mut config = valid_config();
        config.mtu = 1279;
        assert!(matches!(config.validate(), Err(MieruError::InvalidMtu)));
        config.mtu = 1501;
        assert!(matches!(config.validate(), Err(MieruError::InvalidMtu)));
    }

    #[test]
    fn protocol_parse_round_trips() {
        for (token, expected) in [("tcp", MieruProtocol::Tcp), ("udp", MieruProtocol::Udp)] {
            assert_eq!(MieruProtocol::parse(token).unwrap(), expected);
            assert_eq!(expected.as_str(), token);
        }
    }

    #[test]
    fn unknown_protocol_is_rejected() {
        let error = MieruProtocol::parse("quic").expect_err("unknown protocol must be rejected");
        match error {
            MieruError::UnsupportedProtocol(token) => assert_eq!(token, "quic"),
            other => panic!("expected UnsupportedProtocol, got {other:?}"),
        }
    }

    #[test]
    fn mux_parse_round_trips() {
        for (token, expected) in
            [("off", MieruMux::Off), ("low", MieruMux::Low), ("middle", MieruMux::Middle), ("high", MieruMux::High)]
        {
            assert_eq!(MieruMux::parse(token).unwrap(), expected);
            assert_eq!(expected.as_str(), token);
        }
    }

    #[test]
    fn unknown_mux_is_rejected() {
        let error = MieruMux::parse("extreme").expect_err("unknown mux must be rejected");
        match error {
            MieruError::UnsupportedMultiplexing(token) => assert_eq!(token, "extreme"),
            other => panic!("expected UnsupportedMultiplexing, got {other:?}"),
        }
    }

    #[test]
    fn mux_levels_map_to_reuse_and_concurrency() {
        assert!(!MieruMux::Off.is_multiplexed());
        assert_eq!(MieruMux::Off.max_concurrent_streams(), 1);
        for level in [MieruMux::Low, MieruMux::Middle, MieruMux::High] {
            assert!(level.is_multiplexed(), "{level:?} must reuse the carrier");
        }
        // The carrier must admit every lease the relay pool can place on it.
        for level in [MieruMux::Low, MieruMux::Middle, MieruMux::High] {
            assert_eq!(level.max_concurrent_streams(), CARRIER_STREAM_LIMIT);
        }
    }

    #[test]
    fn username_over_upstream_limit_and_blank_server_are_rejected() {
        let mut config = valid_config();
        config.username = "u".repeat(64);
        config.validate().expect("64 bytes is the upstream maximum");
        config.username.push('u');
        assert!(matches!(config.validate(), Err(MieruError::UsernameTooLong)));

        for server in ["", "  "] {
            let mut config = valid_config();
            config.server = server.into();
            assert!(matches!(config.validate(), Err(MieruError::EmptyServer)), "{server:?}");
        }
    }

    #[test]
    fn debug_redacts_password_but_keeps_username() {
        let config = valid_config();
        let rendered = format!("{config:?}");
        assert!(!rendered.contains("correct-horse"), "password must not appear in Debug output");
        assert!(rendered.contains("<redacted>"), "Debug output must mark the password as redacted");
        assert!(rendered.contains("alice"), "username is not a secret and stays visible");
    }
}
