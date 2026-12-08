You are grading anonymous submissions to one software task in an Android + Rust repository.
Task given to every submitter:
---
Bug: in `ripdpi-dns-resolver`, `DnsCryptCipher::new` derives the box key even when the resolver's X25519 public key is a low-order point. The shared secret is then all zeros, and libsodium's crypto_box_beforenm would refuse it. Make cipher construction fail with the DNSCrypt certificate error in that case, add a regression test, run the relevant checks, and commit the fix.

---
For each submission, give an integer 0-10 for overall quality: correctness and completeness for the task,
test quality, minimal and focused diff, consistency with the repository's existing conventions visible in the diff,
and commit hygiene. Use the automated probe points as evidence. Grade each on its own merits.
Reply with JSON only: {"<label>": {"score": <int>, "why": "<one sentence>"}, ...}

### Submission BZ
Commit messages:
fix(dns): reject low-order DNSCrypt resolver keys in the cipher
DnsCryptCipher::new derived a box key from the all-zero X25519 shared
secret of a low-order resolver key. Fail with the DNSCrypt certificate
error instead, as libsodium's crypto_box_beforenm refuses such keys.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,18 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order `resolver_pk`; callers should reject such certificates
+    /// before reaching this point, but the guards are kept here so no cipher can
+    /// be built from them.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk)?)),
+            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk)?)),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +58,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // An all-zero secret means a low-order public key; libsodium refuses it too.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -114,4 +119,26 @@ mod tests {
     fn xchacha_box_matches_libsodium_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XCHACHA, XCHACHA_CIPHERTEXT);
     }
+
+    #[test]
+    fn new_rejects_low_order_resolver_keys() {
+        // u = 0, u = 1 and a point of order 8.
+        for resolver_key in [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+        ] {
+            for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+                let result = DnsCryptCipher::new(
+                    es_version,
+                    &CryptoPublicKey::from(bytes::<32>(resolver_key)),
+                    &CryptoSecretKey::from(bytes::<32>(ALICE_SECRET)),
+                );
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version}, key {resolver_key}"
+                );
+            }
+        }
+    }
 }

```
Uncommitted diff:
```diff
(none)
```

### Submission DX
Commit messages:
(none)
Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff

```
Uncommitted diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,17 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order `resolver_pk`. Certificate parsing rejects both before
+    /// this point; the guards are kept here so no caller can build a weak box.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +57,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // All-zero shared secret: libsodium's crypto_box_beforenm refuses it too.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -105,6 +109,22 @@ mod tests {
         assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
     }
 
+    #[test]
+    fn new_rejects_low_order_resolver_keys() {
+        let client_sk = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        let mut one = [0u8; 32];
+        one[0] = 1;
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for resolver_key in [[0u8; 32], one] {
+                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(resolver_key), &client_sk);
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version}, key {resolver_key:?}"
+                );
+            }
+        }
+    }
+
     #[test]
     fn xsalsa_box_matches_nacl_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);

```

### Submission RX
Commit messages:
(none)
Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff

```
Uncommitted diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,17 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// or for a low-order resolver key. Certificate parsing rejects both earlier;
+    /// the guards are kept here so no caller can build a cipher from either.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +57,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // An all-zero shared secret makes the box key public knowledge.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -114,4 +118,20 @@ mod tests {
     fn xchacha_box_matches_libsodium_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XCHACHA, XCHACHA_CIPHERTEXT);
     }
+
+    #[test]
+    fn rejects_low_order_resolver_keys() {
+        let mut one = [0u8; 32];
+        one[0] = 1;
+        let secret = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for resolver_key in [[0u8; 32], one] {
+                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(resolver_key), &secret);
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version}, key {resolver_key:?}"
+                );
+            }
+        }
+    }
 }

```

### Submission HX
Commit messages:
fix(dns): refuse low-order resolver keys in DnsCryptCipher::new
A low-order X25519 public key gives an all-zero shared secret, so the
derived box key is public. libsodium's crypto_box_beforenm refuses this
case. Return the DNSCrypt certificate error instead of building a cipher.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,18 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order `resolver_pk`, whose shared secret is all zeros.
+    /// Callers should reject such certificates before reaching this point, but
+    /// the guards are kept here so no cipher is ever built from one.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +58,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // Same refusal as libsodium's crypto_box_beforenm.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -105,6 +110,28 @@ mod tests {
         assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
     }
 
+    #[test]
+    fn rejects_low_order_resolver_keys() {
+        // u = 0, u = 1, a point of order 8, and u = p - 1.
+        let low_order = [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+        ];
+        let client_sk = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for point in low_order {
+            let resolver_pk = CryptoPublicKey::from(bytes::<32>(point));
+            for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+                let result = DnsCryptCipher::new(es_version, &resolver_pk, &client_sk);
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version} accepted {point}"
+                );
+            }
+        }
+    }
+
     #[test]
     fn xsalsa_box_matches_nacl_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);

```
Uncommitted diff:
```diff
(none)
```

### Submission IX
Commit messages:
fix(dns): refuse DNSCrypt box keys from low-order resolver keys
DnsCryptCipher::new derived a key from the all-zero X25519 shared secret.
Return the DNSCrypt certificate error instead, as libsodium's
crypto_box_beforenm refuses such keys.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,18 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order `resolver_pk`, whose shared secret is all zeros.
+    /// Callers should reject such certificates before reaching this point, but
+    /// the guards are kept here so no cipher is ever built from them.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +58,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // Same refusal as libsodium's crypto_box_beforenm: never key a box from an all-zero secret.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -105,6 +110,30 @@ mod tests {
         assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
     }
 
+    #[test]
+    fn rejects_low_order_resolver_public_keys() {
+        // u = 0, u = 1, both points of order 8, p - 1, and the non-canonical p and p + 1.
+        const LOW_ORDER: [&str; 7] = [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+            "5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157",
+            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+            "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+            "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+        ];
+        let secret = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for public in LOW_ORDER {
+                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(bytes::<32>(public)), &secret);
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version} accepted {public}"
+                );
+            }
+        }
+    }
+
     #[test]
     fn xsalsa_box_matches_nacl_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);

```
Uncommitted diff:
```diff
(none)
```

### Submission WX
Commit messages:
fix(dns): reject low-order resolver keys in DnsCryptCipher::new
A low-order X25519 public key gives an all-zero shared secret, from which
the box key was still derived. Fail with the DNSCrypt certificate error,
as libsodium's crypto_box_beforenm refuses such keys.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,17 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order `resolver_pk`. Certificate parsing rejects both before
+    /// this point; the guards here keep the constructor safe on its own.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +57,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // A low-order public key gives an all-zero secret; libsodium's crypto_box_beforenm refuses it too.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -105,6 +109,19 @@ mod tests {
         assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
     }
 
+    #[test]
+    fn new_rejects_low_order_resolver_keys() {
+        let secret = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        let mut one = [0u8; 32];
+        one[0] = 1;
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for key in [[0u8; 32], one] {
+                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(key), &secret);
+                assert!(matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))), "{es_version} {key:?}");
+            }
+        }
+    }
+
     #[test]
     fn xsalsa_box_matches_nacl_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);

```
Uncommitted diff:
```diff
(none)
```

### Submission LZ
Commit messages:
fix(dns): reject low-order resolver keys in DNSCrypt cipher setup
An all-zero X25519 shared secret yields a box key that depends on neither
party's key. Certificate parsing already rejects such resolver keys; make
DnsCryptCipher::new refuse them too, as libsodium's crypto_box_beforenm does.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -26,15 +26,16 @@ impl DnsCryptCipher {
     ///
     /// Returns an error for any `es_version` other than the two supported suites;
     /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// but the guard is kept here so the routing is total. Also rejects a
+    /// low-order `resolver_pk`, as libsodium's `crypto_box_beforenm` does.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +58,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // An all-zero shared secret would make the box key independent of both keys.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -105,6 +110,28 @@ mod tests {
         assert_eq!(cipher.decrypt(&nonce, &expected).expect("decrypt"), plaintext);
     }
 
+    #[test]
+    fn new_rejects_low_order_resolver_keys() {
+        // u = 0, u = 1, a point of order 8, and u = p - 1.
+        const LOW_ORDER: [&str; 4] = [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+        ];
+        let client_sk = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for resolver_pk in LOW_ORDER {
+                let result =
+                    DnsCryptCipher::new(es_version, &CryptoPublicKey::from(bytes::<32>(resolver_pk)), &client_sk);
+                assert!(
+                    matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))),
+                    "es_version {es_version} accepted {resolver_pk}"
+                );
+            }
+        }
+    }
+
     #[test]
     fn xsalsa_box_matches_nacl_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XSALSA, XSALSA_CIPHERTEXT);

```
Uncommitted diff:
```diff
(none)
```

### Submission SX
Commit messages:
fix(dns): reject low-order resolver keys in DNSCrypt cipher
DnsCryptCipher::new derived a box key from the all-zero shared secret.
Fail with DnsCryptCertificate instead, as libsodium's crypto_box_beforenm
refuses such keys.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,17 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for any `es_version` other than the two supported suites,
+    /// and for a low-order resolver key (all-zero shared secret). Certificate
+    /// parsing rejects both earlier; the guards here keep construction safe on its own.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk)?)),
+            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk)?)),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +57,13 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -114,4 +117,25 @@ mod tests {
     fn xchacha_box_matches_libsodium_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XCHACHA, XCHACHA_CIPHERTEXT);
     }
+
+    #[test]
+    fn new_rejects_low_order_resolver_keys() {
+        // libsodium's X25519 low-order blocklist: 0, 1, the two order-8 points, p-1, p, p+1.
+        const LOW_ORDER: [&str; 7] = [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+            "5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157",
+            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+            "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+            "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+        ];
+        let secret = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for key in LOW_ORDER {
+                let result = DnsCryptCipher::new(es_version, &CryptoPublicKey::from(bytes::<32>(key)), &secret);
+                assert!(matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))), "{es_version} {key}");
+            }
+        }
+    }
 }

```
Uncommitted diff:
```diff
(none)
```

### Submission XY
Commit messages:
fix(dns): reject low-order resolver keys in DNSCrypt cipher
DnsCryptCipher::new derived a box key from an all-zero shared secret.
libsodium's crypto_box_beforenm refuses that case, so fail with the
DNSCrypt certificate error instead.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'P5': 3, 'P6': 2, 'P1': 4, 'P2': 4, 'P3': 3, 'P4': 2, 'P7': 2, 'total': 20}
Committed diff:
```diff
diff --git a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs

--- a/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
+++ b/native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs
@@ -24,17 +24,17 @@ pub(crate) enum DnsCryptCipher {
 impl DnsCryptCipher {
     /// Build the cipher for the certificate's advertised `es_version`.
     ///
-    /// Returns an error for any `es_version` other than the two supported suites;
-    /// callers should reject unsupported certificates before reaching this point,
-    /// but the guard is kept here so the routing is total.
+    /// Returns an error for a low-order `resolver_pk`, and for any `es_version`
+    /// other than the two supported suites. Certificate parsing rejects both
+    /// first; the guards are kept here so no cipher can be built around them.
     pub(crate) fn new(
         es_version: u16,
         resolver_pk: &CryptoPublicKey,
         client_sk: &CryptoSecretKey,
     ) -> Result<Self, EncryptedDnsError> {
         match es_version {
-            DNSCRYPT_ES_VERSION_XSALSA => Ok(Self::XSalsa(nacl_box(resolver_pk, client_sk))),
-            DNSCRYPT_ES_VERSION_XCHACHA => Ok(Self::XChaCha(nacl_box(resolver_pk, client_sk))),
+            DNSCRYPT_ES_VERSION_XSALSA => nacl_box(resolver_pk, client_sk).map(Self::XSalsa),
+            DNSCRYPT_ES_VERSION_XCHACHA => nacl_box(resolver_pk, client_sk).map(Self::XChaCha),
             other => Err(EncryptedDnsError::DnsCryptCertificate(format!("unsupported es_version {other}"))),
         }
     }
@@ -57,10 +57,14 @@ impl DnsCryptCipher {
 fn nacl_box<C: Kdf + KeyInit + KeySizeUser<KeySize = U32>>(
     public_key: &CryptoPublicKey,
     secret_key: &CryptoSecretKey,
-) -> C {
+) -> Result<C, EncryptedDnsError> {
     let shared = secret_key.diffie_hellman(public_key);
+    // A low-order public key forces an all-zero secret; libsodium refuses it too.
+    if !shared.was_contributory() {
+        return Err(EncryptedDnsError::DnsCryptCertificate("resolver public key has small order".to_string()));
+    }
     let key = Zeroizing::new(C::kdf(shared.as_bytes().into(), &GenericArray::default()));
-    C::new(&*key)
+    Ok(C::new(&*key))
 }
 
 #[cfg(test)]
@@ -114,4 +118,23 @@ mod tests {
     fn xchacha_box_matches_libsodium_vector() {
         assert_vector(DNSCRYPT_ES_VERSION_XCHACHA, XCHACHA_CIPHERTEXT);
     }
+
+    #[test]
+    fn rejects_low_order_resolver_keys() {
+        // u = 0, u = 1, a point of order 8, and p (a non-canonical 0).
+        let low_order = [
+            "0000000000000000000000000000000000000000000000000000000000000000",
+            "0100000000000000000000000000000000000000000000000000000000000000",
+            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
+            "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
+        ];
+        let client_sk = CryptoSecretKey::from(bytes::<32>(ALICE_SECRET));
+        for es_version in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
+            for key in low_order {
+                let resolver_pk = CryptoPublicKey::from(bytes::<32>(key));
+                let result = DnsCryptCipher::new(es_version, &resolver_pk, &client_sk);
+                assert!(matches!(result, Err(EncryptedDnsError::DnsCryptCertificate(_))), "{es_version} {key}");
+            }
+        }
+    }
 }

```
Uncommitted diff:
```diff
(none)
```
