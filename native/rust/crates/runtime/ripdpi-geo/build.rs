fn main() -> Result<(), Box<dyn std::error::Error>> {
    let schema = "proto/geosite.proto";
    println!("cargo:rerun-if-changed={schema}");
    let output = std::path::PathBuf::from(std::env::var_os("OUT_DIR").ok_or("missing OUT_DIR")?);
    prost_build::Config::new()
        .file_descriptor_set_path(output.join("geosite.proto.pb"))
        .skip_source_info()
        .protoc_executable(protoc_bin_vendored::protoc_bin_path()?)
        .default_package_filename("geosite")
        .compile_protos(&[schema], &["proto"])?;
    Ok(())
}
