#![warn(clippy::undocumented_unsafe_blocks)]
#![warn(clippy::multiple_unsafe_ops_per_block)]

use std::env;
use std::path::{Path, PathBuf};

pub fn repo_root() -> PathBuf {
    if let Some(root) = env::var_os("RIPDPI_REPO_ROOT") {
        return PathBuf::from(root);
    }

    let workspace = cargo_workspace_root();
    workspace.parent().and_then(Path::parent).unwrap_or(&workspace).to_path_buf()
}

pub fn contract_fixture_path(name: &str) -> PathBuf {
    if let Some(dir) = env::var_os("RIPDPI_CONTRACT_FIXTURES_DIR") {
        return PathBuf::from(dir).join(name);
    }
    let root = repo_root();
    let android = root.join("external/android-libraries/contract-fixtures").join(name);
    if android.is_file() { android } else { root.join("contract-fixtures").join(name) }
}

pub fn assert_contract_fixture(name: &str, actual: &str) {
    golden_test_support::assert_golden_file(&contract_fixture_path(name), actual);
}

fn cargo_workspace_root() -> PathBuf {
    let manifest_dir = env::var_os("CARGO_MANIFEST_DIR").map_or_else(|| PathBuf::from("."), PathBuf::from);
    manifest_dir
        .ancestors()
        .find(|ancestor| {
            ancestor.join("Cargo.toml").exists()
                && ancestor.file_name().is_some_and(|name| name == "rust")
                && ancestor.parent().is_some_and(|parent| parent.file_name().is_some_and(|name| name == "native"))
        })
        .map_or(manifest_dir.clone(), PathBuf::from)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::sync::Mutex;
    use std::time::{SystemTime, UNIX_EPOCH};

    static ENV_LOCK: Mutex<()> = Mutex::new(());

    struct EnvRestore {
        key: &'static str,
        previous: Option<std::ffi::OsString>,
    }

    impl EnvRestore {
        fn set(key: &'static str, value: &Path) -> Self {
            let previous = env::var_os(key);
            // SAFETY: every environment access of these tests runs under `ENV_LOCK`, which the caller holds.
            unsafe { env::set_var(key, value) };
            Self { key, previous }
        }
    }

    impl Drop for EnvRestore {
        fn drop(&mut self) {
            if let Some(previous) = &self.previous {
                // SAFETY: the test still holds `ENV_LOCK`; its guard is declared before this value.
                unsafe { env::set_var(self.key, previous) };
            } else {
                // SAFETY: the test still holds `ENV_LOCK`; its guard is declared before this value.
                unsafe { env::remove_var(self.key) };
            }
        }
    }

    fn unique_temp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now().duration_since(UNIX_EPOCH).expect("system time").as_nanos();
        let path = env::temp_dir().join(format!("ripdpi-repo-test-support-{label}-{}-{nanos}", std::process::id()));
        fs::create_dir_all(&path).expect("create temp dir");
        path
    }

    #[test]
    fn repo_root_prefers_explicit_env_override() {
        let _guard = ENV_LOCK.lock().expect("env lock");
        let expected = unique_temp_dir("repo-root");
        let _restore = EnvRestore::set("RIPDPI_REPO_ROOT", &expected);

        assert_eq!(repo_root(), expected);
    }

    #[test]
    fn contract_fixture_path_prefers_specific_fixture_dir_override() {
        let _guard = ENV_LOCK.lock().expect("env lock");
        let expected = unique_temp_dir("contract-fixtures");
        let _restore = EnvRestore::set("RIPDPI_CONTRACT_FIXTURES_DIR", &expected);

        assert_eq!(contract_fixture_path("handle_contract.json"), expected.join("handle_contract.json"));
    }

    #[test]
    fn repo_root_holds_the_shared_contract_fixtures() {
        let _guard = ENV_LOCK.lock().expect("env lock");
        if env::var_os("RIPDPI_CONTRACT_FIXTURES_DIR").is_none() {
            let local = repo_root().join("contract-fixtures");
            let shared = repo_root().join("external/android-libraries/contract-fixtures");
            assert_eq!(contract_fixture_path("handle_contract.json"), shared.join("handle_contract.json"));
            assert_eq!(
                contract_fixture_path("diagnostics_progress_fields.json"),
                local.join("diagnostics_progress_fields.json")
            );
            for entry in std::fs::read_dir(shared).expect("Android fixtures") {
                let peer = local.join(entry.unwrap().file_name());
                assert!(!peer.is_file(), "duplicate fixture: {}", peer.display());
            }
        }
    }
}
