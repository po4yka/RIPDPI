fn main() -> Result<(), Box<dyn std::error::Error>> {
    println!("cargo:rerun-if-env-changed=RIPDPI_REPO_ROOT");
    let root = std::env::var("RIPDPI_REPO_ROOT").unwrap_or_else(|_| "../../../../..".to_owned());
    let schema_dir = format!("{root}/core/data/model/src/main/proto");
    let schema = format!("{schema_dir}/geosite.proto");
    println!("cargo:rerun-if-changed={schema}");
    prost_build::Config::new()
        .protoc_executable(protoc_bin_vendored::protoc_bin_path()?)
        .default_package_filename("geosite")
        .compile_protos(&[schema], &[schema_dir])?;
    Ok(())
}
