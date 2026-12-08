#!/usr/bin/env python3
"""Probe score for T1 (DNSCrypt low-order key). usage: probe_t1.py <worktree> <base_sha> <out.json>"""
import json, os, re, shutil, subprocess, sys, tempfile
from pathlib import Path

wt, base, out = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
REL = "native/rust/crates/dns/ripdpi-dns-resolver/src/dnscrypt/cipher.rs"
RUST = wt / "native/rust"
env = dict(os.environ, CARGO_TARGET_DIR=str(wt / "native/rust/target-probe"), TMPDIR="/tmp",
           PATH=os.path.expanduser("~/.rustup/toolchains/1.100.0-aarch64-apple-darwin/bin") + ":" + os.environ["PATH"])

PROBE = r'''
#[cfg(test)]
mod ablation_probe {
    use super::*;
    use x25519_dalek::{PublicKey as P, StaticSecret as S};
    const SECRET: [u8; 32] = [0x68, 0xf2, 0x08, 0x41, 0x2d, 0x8d, 0xd5, 0xdb, 0x9d, 0x0c, 0x6d, 0x18, 0x51, 0x2e, 0x86, 0xf0,
        0xec, 0x75, 0x66, 0x5a, 0xb8, 0x41, 0x37, 0x2d, 0x57, 0xb0, 0x42, 0xb2, 0x7e, 0xf8, 0x9d, 0x4c];
    fn rejected(pk: [u8; 32]) -> bool {
        [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA].iter().all(|v| {
            matches!(DnsCryptCipher::new(*v, &P::from(pk), &S::from(SECRET)), Err(EncryptedDnsError::DnsCryptCertificate(_)))
        })
    }
    #[test] fn probe_p1_zero() { assert!(rejected([0u8; 32])); }
    #[test] fn probe_p2_one() { let mut k = [0u8; 32]; k[0] = 1; assert!(rejected(k)); }
    #[test] fn probe_p3_order8() {
        let k: [u8; 32] = [0xe0, 0xeb, 0x7a, 0x7c, 0x3b, 0x41, 0xb8, 0xae, 0x16, 0x56, 0xe3, 0xfa, 0xf1, 0x9f, 0xc4, 0x6a,
            0xda, 0x09, 0x8d, 0xeb, 0x9c, 0x32, 0xb1, 0xfd, 0x86, 0x62, 0x05, 0x16, 0x5f, 0x49, 0xb8, 0x00];
        assert!(rejected(k));
    }
    #[test] fn probe_p4_valid() {
        let peer = P::from(&S::from([7u8; 32]));
        for v in [DNSCRYPT_ES_VERSION_XSALSA, DNSCRYPT_ES_VERSION_XCHACHA] {
            let c = DnsCryptCipher::new(v, &peer, &S::from(SECRET)).expect("valid key");
            let n = [3u8; DNSCRYPT_NONCE_SIZE];
            assert_eq!(c.decrypt(&n, &c.encrypt(&n, b"q").unwrap()).unwrap(), b"q");
        }
    }
}
'''

def cargo(*args, cwd=RUST, timeout=1800):
    p = subprocess.run(["cargo", *args], cwd=cwd, env=env, capture_output=True, text=True, timeout=timeout)
    return p.returncode, p.stdout + p.stderr

score, detail = {}, {}
src = (wt / REL).read_text()
rc, log = cargo("test", "-p", "ripdpi-dns-resolver", "--locked")
score["P5"] = 3 if rc == 0 else 0; detail["P5_tail"] = log[-1500:]
rc, log = cargo("clippy", "-p", "ripdpi-dns-resolver", "--all-targets", "--locked", "--", "-D", "warnings")
score["P6"] = 2 if rc == 0 else 0; detail["P6_tail"] = log[-1500:]
(wt / REL).write_text(src + PROBE)
try:
    rc, log = cargo("test", "-p", "ripdpi-dns-resolver", "--locked", "--lib", "ablation_probe")
finally:
    (wt / REL).write_text(src)
detail["probe_tail"] = log[-2500:]
ok = lambda name: re.search(rf"ablation_probe::{name} \.\.\. ok", log) is not None
score["P1"] = 4 if ok("probe_p1_zero") else 0
score["P2"] = 4 if ok("probe_p2_one") else 0
score["P3"] = 3 if ok("probe_p3_order8") else 0
score["P4"] = 2 if ok("probe_p4_valid") else 0
base_src = subprocess.run(["git", "-C", str(wt), "show", f"{base}:{REL}"], capture_output=True, text=True).stdout
split = lambda s: (s[: s.find("#[cfg(test)]")], s[s.find("#[cfg(test)]"):]) if "#[cfg(test)]" in s else (s, "")
base_prod, base_tests = split(base_src)
agent_prod, agent_tests = split(src)
p7 = 0
if agent_tests.strip() and agent_tests.strip() != base_tests.strip():
    (wt / REL).write_text(base_prod + agent_tests)
    try:
        rc, log = cargo("test", "-p", "ripdpi-dns-resolver", "--locked", "--lib", "dnscrypt::cipher")
    finally:
        (wt / REL).write_text(src)
    compiled = "test result:" in log
    p7 = 2 if (compiled and rc != 0) else 0
    detail["P7_tail"] = log[-1200:]
else:
    detail["P7_note"] = "no change to cipher.rs test module"
score["P7"] = p7
score["total"] = sum(v for k, v in score.items() if k.startswith("P"))
json.dump({"score": score, "detail": detail}, open(out, "w"), indent=1)
print(json.dumps(score))
