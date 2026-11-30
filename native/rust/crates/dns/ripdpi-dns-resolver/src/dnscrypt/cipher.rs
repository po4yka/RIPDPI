use crypto_secretbox::aead::generic_array::GenericArray;
use crypto_secretbox::aead::{Aead, Error as AeadError};
use crypto_secretbox::consts::U32;
use crypto_secretbox::{Kdf, KeyInit, KeySizeUser, XChaCha20Poly1305, XSalsa20Poly1305};
use x25519_dalek::{PublicKey as CryptoPublicKey, StaticSecret as CryptoSecretKey};
use zeroize::Zeroizing;

use crate::types::EncryptedDnsError;

use super::{DNSCRYPT_ES_VERSION_XCHACHA, DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_NONCE_SIZE};

/// The DNSCrypt-v2 cipher suite selected by a certificate's `es_version`.
///
/// Both NaCl boxes use a 24-byte nonce and implement [`Aead`];
/// only the underlying AEAD primitive differs. Everything else in the framing —
/// client magic, padding, nonce-prefix handling, response magic — is identical.
pub(crate) enum DnsCryptCipher {
    /// `es_version` 0x0001 — classic NaCl box (XSalsa20Poly1305).
    XSalsa(XSalsa20Poly1305),
    /// `es_version` 0x0002 — XChaCha20Poly1305.
    XChaCha(XChaCha20Poly1305),
}

impl DnsCryptCipher {
    /// Build the cipher for the certificate's advertised `es_version`.
    ///
    /// Returns an error for any `es_version` other than the two supported suites;
    /// callers should reject unsupported certificates before reaching this point,
    /// but the guard is kept here so the routing is total.
    pub(crate) fn new(
        es_version: u16,
        resolver_pk: &CryptoPublicKey,
        client_sk: &CryptoSecretKey,
    ) -> Result<Self, EncryptedDnsError> {
        match es_version {
            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
            other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
        }
    }

    pub(crate) fn encrypt(&self, nonce: &[u8; DNSCRYPT_NONCE_SIZE], plaintext: &[u8]) -> Result<Vec<u8>, AeadError> {
        match self {
            Self::XSalsa(b) => b.encrypt(nonce.into(), plaintext),
            Self::XChaCha(b) => b.encrypt(nonce.into(), plaintext),
        }
    }

    pub(crate) fn decrypt(&self, nonce: &[u8; DNSCRYPT_NONCE_SIZE], ciphertext: &[u8]) -> Result<Vec<u8>, AeadError> {
        match self {
            Self::XSalsa(b) => b.decrypt(nonce.into(), ciphertext),
            Self::XChaCha(b) => b.decrypt(nonce.into(), ciphertext),
        }
    }
}

fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
    public_key: &CryptoPublicKey,
    secret_key: &CryptoSecretKey,
) -> Result<C, EncryptedDnsError> {
    let shared = secret_key.diffie_hellman(public_key);
    if !shared.was_contributory() {
        return Err(EncryptedDnsError::DnsCryptCertificate("low-order resolver public key".to_string()));
    }
    let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
    Ok(C::new(&*key))
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALICE_SECRET: &str = "68f208412d8dd5db9d0c6d18512e86f0ec75665ab841372d57b042b27ef89d4c";
    const BOB_PUBLIC: &str = "e8980c86e032f1eb2975052e8d65bddd15c3b59641174ec9678a53789d92c754";
    const NONCE: &str = "69696ee955b62b73cd62bda875fc73d68219e0036b7a0b37";
    const PLAINTEXT: &str = concat!(
        "be075fc53c81f2d5cf141316ebeb0c7b5228c52a4c62cbd44b66849b64244ffce5ecbaaf33bd751a1ac728d45e6c6129",
        "6cdc3c01233561f41db66cce314adb310e3be8250c46f06dceea3a7fa1348057e2f6556ad6b1318a024a838f21af1fde",
        "048977eb48f59ffd4924ca1c60902e52f0a089bc76897040e082f937763848645e0705",
    );
    const XSALSA_CIPHERTEXT: &str = concat!(
        "c03f27d188ef650cd12936913137bb17ed4c98c2648939e2e1d2e855470a7b8c632cabfd5ab3b3c2d313dc8c9ecf5da1",
        "73e1f9c318cdef1dced6d2519e695085e6b5c401a2bd5331442986c7076d412625497c4cb2fd94c6f1039610",
        "33b2c930d7e82e0341f29d3879bd6ab9d881ea3a1f365d634e653c6e171aac7fc1e76934d23be6f04a54010808dbf0f9bd30f63b68d026",
    );
    const XCHACHA_CIPHERTEXT: &str = concat!(
        "0cd5ed093de698c8e410d0d451df2f5283057376b947b9b7392b956e5d675f309218acce8cf85f6c",
        "f6a9e2e09ef8c5b0f97c661ee21b1b3418be566692634056a92b4034d5d0cf14c52420a488b7f0da",
        "0c5740dfc6b85397d3a8f679e84303e8d3f8b048abdb2dd79183b0a62683a1bc2a527fc9b82c5ffa",
        "c4a684bcfeadfdcd28930b2dbe597f4716a658ccfca5b44049e06c",
    );

    fn bytes<const N: usize>(value: &str) -> [u8; N] {
        hex::decode(value).expect("hex").try_into().expect("length")
    }

    fn assert_vector(es_version: u16, ciphertext: &str) {
        let cipher = DnsCryptCipher::new(
            es_version,
            &CryptoPublicKey::from(bytes::<32>(BOB_PUBLIC)),
            &CryptoSecretKey::from(bytes::<32>(ALICE_SECRET)),
        )
        .expect("supported es_version");
        let nonce = bytes::<DNSCRYPT_NONCE_SIZE>(NONCE);
        let plaintext = hex::decode(PLAINTEXT).expect("hex");
        let expected = hex::decode(ciphertext).expect("hex");
        assert_eq!(cipher.encrypt(&nonce, &plaintext).expect("encrypt"), expected);
        assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
    }

    #[test]
    fn xsalsa_box_matches_nacl_vector() {
        assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);
    }

    #[test]
    fn xchacha_box_matches_libsodium_vector() {
        assert_vector(DNSCRYPT_ES_VERSION_XCHACHA, XCHACHA_CIPHERTEXT);
    }

    #[test]
    fn low_order_resolver_key_is_rejected() {
        let mut one = [0u8; 32];
        one[0] = 1;
        let secret = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
        for low_order in [[0u8; 32], one] {
            for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(low_order), &secret);
                assert!(matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))));
            }
        }
    }
}
