#[test]
fn android_uses_the_canonical_geosite_descriptor() {
    let root = std::env::var_os("RIPDPI_REPO_ROOT").map_or_else(
        || std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../../.."),
        std::path::PathBuf::from,
    );
    let android = root.join("external/android-libraries/core/data/model/src/main/proto/geosite.proto.pb");
    let descriptor = include_bytes!(concat!(env!("OUT_DIR"), "/geosite.proto.pb"));
    assert_eq!(std::fs::read(android).expect("Android GeoSite descriptor"), descriptor.as_slice());
}
