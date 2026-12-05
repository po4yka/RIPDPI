use super::fake_tls_mod::apply_fake_tls_mod_token;

#[test]
fn apply_fake_tls_mod_all_tokens() {
    use crate::{DesyncGroup, FM_DUPSID, FM_ORIG, FM_PADENCAP, FM_RAND, FM_RNDSNI};

    let mut group = DesyncGroup::new(0);
    apply_fake_tls_mod_token(&mut group, "rand", "--fake-tls-mod", "rand").unwrap();
    assert_eq!(group.actions.fake_mod, FM_RAND);

    apply_fake_tls_mod_token(&mut group, "orig", "--fake-tls-mod", "orig").unwrap();
    assert_eq!(group.actions.fake_mod, FM_RAND | FM_ORIG);

    apply_fake_tls_mod_token(&mut group, "rndsni", "--fake-tls-mod", "rndsni").unwrap();
    assert_eq!(group.actions.fake_mod, FM_RAND | FM_ORIG | FM_RNDSNI);

    apply_fake_tls_mod_token(&mut group, "dupsid", "--fake-tls-mod", "dupsid").unwrap();
    assert_eq!(group.actions.fake_mod, FM_RAND | FM_ORIG | FM_RNDSNI | FM_DUPSID);

    apply_fake_tls_mod_token(&mut group, "padencap", "--fake-tls-mod", "padencap").unwrap();
    assert_eq!(group.actions.fake_mod, FM_RAND | FM_ORIG | FM_RNDSNI | FM_DUPSID | FM_PADENCAP);
}

#[test]
fn apply_fake_tls_mod_rejects_unknown_token() {
    use crate::DesyncGroup;
    let mut group = DesyncGroup::new(0);
    assert!(apply_fake_tls_mod_token(&mut group, "bogus", "--fake-tls-mod", "bogus").is_err());
}

#[test]
fn apply_fake_tls_mod_msize_key() {
    use crate::DesyncGroup;
    let mut group = DesyncGroup::new(0);
    apply_fake_tls_mod_token(&mut group, "m=256", "--fake-tls-mod", "m=256").unwrap();
    assert_eq!(group.actions.fake_tls_size, 256);

    let mut group2 = DesyncGroup::new(0);
    apply_fake_tls_mod_token(&mut group2, "msize=512", "--fake-tls-mod", "msize=512").unwrap();
    assert_eq!(group2.actions.fake_tls_size, 512);
}
