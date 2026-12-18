use super::profile::HEADER_NONCE_SIZE;

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum AwgParamsError {
    UnsupportedWireProfile,
    ScalarOutOfRange { name: &'static str, value: i32, limit: i32 },
    HandshakeSizeCollision,
    JunkRangeInverted { jmin: u32, jmax: u32 },
    HeaderOutOfRange { index: usize, value: String },
    HeaderCollision { a: usize, b: usize },
    PaddingTooLarge { index: usize, value: i64, limit: u32 },
    InvalidSignature { index: usize },
    InvalidHeaderProtectionKey,
    HeaderProtectionPaddingTooSmall { index: usize, value: u32 },
    InvalidRange { name: &'static str },
}

impl std::fmt::Display for AwgParamsError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::ScalarOutOfRange { name, value, limit } => {
                write!(f, "AmneziaWG {name} ({value}) must be in 0..={limit}")
            }
            Self::HandshakeSizeCollision => write!(f, "AmneziaWG handshake packet sizes must differ"),
            Self::UnsupportedWireProfile => write!(f, "Unsupported AmneziaWG wire profile"),
            Self::JunkRangeInverted { jmin, jmax } => {
                write!(f, "AmneziaWG jmin ({jmin}) is greater than jmax ({jmax})")
            }
            Self::HeaderOutOfRange { index, value } => {
                write!(f, "AmneziaWG h{} value ({value}) does not fit in a u32 header", index + 1)
            }
            Self::HeaderCollision { a, b } => {
                write!(f, "AmneziaWG h{} and h{} overlap", a + 1, b + 1)
            }
            Self::PaddingTooLarge { index, value, limit } => {
                write!(f, "AmneziaWG s{} padding ({value}) exceeds the per-packet limit ({limit})", index + 1)
            }
            Self::InvalidSignature { index } => {
                write!(f, "AmneziaWG i{} is not a supported signature program", index + 1)
            }
            Self::InvalidHeaderProtectionKey => {
                write!(f, "AmneziaWG HeaderProtectionKey must be a base64 32-byte key")
            }
            Self::HeaderProtectionPaddingTooSmall { index, value } => {
                write!(f, "AmneziaWG header protection requires S{} >= {} (got {value})", index + 1, HEADER_NONCE_SIZE)
            }
            Self::InvalidRange { name } => {
                write!(f, "AmneziaWG {name} must be a decimal value or lo-hi range up to 65535")
            }
        }
    }
}

impl std::error::Error for AwgParamsError {}
