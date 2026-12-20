use super::*;
use crate::runtime_policy::test_support::autolearn_config;
use serde_json::json;
use std::fs;

fn call(path: &Path, request: Value) -> Value {
    serde_json::from_str(&manage_learned_hosts(path, &request.to_string())).unwrap()
}

fn action(name: &str, row: &Value) -> Value {
    json!({"action":name,"scopeKey":row["scopeKey"],"host":row["host"],"revision":row["revision"]})
}

fn fixture(groups: &[usize]) -> LearnedHostRecord {
    LearnedHostRecord { preferred_groups: groups.to_vec(), updated_at_ms: 12, ..Default::default() }
}

#[test]
fn offline_pages_filter_before_cursor_and_forget_only_selected_scope() {
    let temp = tempfile::tempdir().unwrap();
    let path = temp.path().join("hosts.json");
    assert_eq!(call(&path, json!({"action":"list"}))["entries"], json!([]));
    let record = fixture(&[1]);
    let mut hosts: BTreeMap<_, _> = (0..105).map(|i| (format!("selected-{i:03}.test"), &record)).collect();
    hosts.insert("irrelevant.test".into(), &record);
    let store = json!({"version":1,"fingerprint":"fixture","scopes":{"a":{"hosts":hosts},"b":{"hosts":{"selected-000.test":record}}}});
    fs::write(&path, store.to_string()).unwrap();
    let by_scope = call(&path, json!({"action":"list","query":"B"}));
    assert_eq!(by_scope["entries"].as_array().unwrap().len(), 1);
    assert_eq!(by_scope["entries"][0]["scopeKey"], "b");
    let first = call(&path, json!({"action":"list","query":"SELECTED"}));
    assert_eq!(first["entries"].as_array().unwrap().len(), 100);
    let second = call(
        &path,
        json!({"action":"list","query":"selected","afterScopeKey":first["nextScopeKey"],"afterHost":first["nextHost"]}),
    );
    assert_eq!(second["entries"].as_array().unwrap().len(), 6);
    let row = &first["entries"][0];
    assert_eq!(call(&path, action("recheck", row))["status"], "unavailable");
    assert_eq!(call(&path, action("forget", row))["status"], "ok");
    assert_eq!(call(&path, action("forget", row))["status"], "stale");
    let mut expected = store;
    expected["scopes"]["a"]["hosts"].as_object_mut().unwrap().remove("selected-000.test");
    assert_eq!(serde_json::from_slice::<Value>(&fs::read(&path).unwrap()).unwrap(), expected);
}

#[test]
fn offline_unknown_or_damaged_store_fails_without_replacing_it() {
    let temp = tempfile::tempdir().unwrap();
    let path = temp.path().join("hosts.json");
    for data in ["{", r#"{"version":2,"fingerprint":"next","scopes":{}}"#] {
        fs::write(&path, data).unwrap();
        assert_eq!(call(&path, json!({"action":"list"}))["status"], "failed");
        assert_eq!(fs::read_to_string(&path).unwrap(), data);
    }
}

struct Probe {
    result: Option<usize>,
}
impl LearnedHostProbe for Probe {
    fn network_identity(&self) -> Option<String> {
        Some("network-a".into())
    }
    fn check(&self, host: &str, _: Instant) -> std::io::Result<usize> {
        assert_eq!(host, "saved.example");
        self.result.ok_or(std::io::ErrorKind::TimedOut.into())
    }
}

struct ForgetDuringCheck {
    path: std::path::PathBuf,
    row: Value,
}

impl LearnedHostProbe for ForgetDuringCheck {
    fn network_identity(&self) -> Option<String> {
        Some("network-a".into())
    }
    fn check(&self, host: &str, _: Instant) -> std::io::Result<usize> {
        assert_eq!(host, self.row["host"]);
        assert_eq!(call(&self.path, action("forget", &self.row))["status"], "ok");
        Ok(0)
    }
}

#[test]
fn an_active_check_needs_current_scope_row_and_one_time_confirmation() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("hosts.json");
    let mut config = autolearn_config(2, 16);
    config.host_autolearn.store_path = Some(path.to_string_lossy().into());
    config.adaptive.network_scope_key = Some("wifi".into());
    let owner = ManagedHostPolicy::load(Arc::new(config));
    owner.write().unwrap().learned_hosts_by_scope = BTreeMap::from([
        ("wifi".into(), BTreeMap::from([("saved.example".into(), fixture(&[1]))])),
        ("other".into(), BTreeMap::from([("saved.example".into(), fixture(&[1]))])),
    ]);
    let probe: Arc<dyn LearnedHostProbe> = Arc::new(Probe { result: None });
    owner.set_probe(Some(&probe));
    let page = call(&path, json!({"action":"list"}));
    assert_eq!(page["activeScopeKey"], "wifi");
    let other = &page["entries"][0];
    let row = &page["entries"][1];
    assert_eq!(call(&path, action("recheck", other))["status"], "unavailable");
    assert_eq!(call(&path, action("recheck", row))["status"], "inconclusive");
    let probe: Arc<dyn LearnedHostProbe> = Arc::new(Probe { result: Some(0) });
    owner.set_probe(Some(&probe));
    let ready = call(&path, action("recheck", row));
    assert_eq!(ready["status"], "ready");
    assert_eq!(call(&path, json!({"action":"list"}))["entries"], page["entries"]);
    let mut confirm = action("confirm", row);
    confirm["confirmation"] = ready["confirmation"].clone();
    assert_eq!(call(&path, confirm.clone())["status"], "ok");
    assert_eq!(call(&path, confirm)["status"], "stale");
    let applied = call(&path, json!({"action":"list"}));
    assert_eq!(applied["entries"][1]["preferredGroups"], json!([0]));
    assert_eq!(applied["entries"][1]["groupStats"][0]["successCount"], 1);
    assert_eq!(applied["entries"][0], *other);
    let row = &applied["entries"][1];
    let pending = call(&path, action("recheck", row));
    assert_eq!(call(&path, action("forget", row))["status"], "ok");
    let mut confirm = action("confirm", row);
    confirm["confirmation"] = pending["confirmation"].clone();
    assert_eq!(call(&path, confirm)["status"], "stale");
    owner
        .write()
        .unwrap()
        .learned_hosts_by_scope
        .entry("wifi".into())
        .or_default()
        .insert("saved.example".into(), fixture(&[1]));
    let row = call(&path, json!({"action":"list"}))["entries"][1].clone();
    let deleting: Arc<dyn LearnedHostProbe> = Arc::new(ForgetDuringCheck { path: path.clone(), row: row.clone() });
    owner.set_probe(Some(&deleting));
    assert_eq!(call(&path, action("recheck", &row))["status"], "stale");
    drop(owner);
    let final_page = call(&path, json!({"action":"list"}));
    assert_eq!(final_page["entries"], json!([other]));
    assert!(final_page["activeScopeKey"].is_null());
}

#[test]
fn concurrent_owners_reject_edits_and_failed_live_write_restores_the_row() {
    let temp = tempfile::tempdir().unwrap();
    let path = temp.path().join("store");
    let mut config = autolearn_config(1, 5);
    config.host_autolearn.store_path = Some(path.to_string_lossy().into());
    let config = Arc::new(config);
    let first = ManagedHostPolicy::load(config.clone());
    let second = ManagedHostPolicy::load(config);
    assert_eq!(call(&path, json!({"action":"list"}))["status"], "busy");
    drop(second);
    first
        .write()
        .unwrap()
        .learned_hosts_by_scope
        .entry("default".into())
        .or_default()
        .insert("saved.example".into(), fixture(&[0]));
    let before = call(&path, json!({"action":"list"}));
    fs::remove_file(&path).unwrap();
    fs::create_dir(&path).unwrap();
    assert_eq!(call(&path, action("forget", &before["entries"][0]))["status"], "failed");
    assert_eq!(call(&path, json!({"action":"list"})), before);
}

#[cfg(unix)]
#[test]
fn live_alias_before_file_creation_forgets_durably() {
    use std::os::unix::fs::symlink;
    let temp = tempfile::tempdir().unwrap();
    let direct = temp.path().join("private");
    fs::create_dir(&direct).unwrap();
    let alias = temp.path().join("alias");
    symlink(&direct, &alias).unwrap();
    let mut config = autolearn_config(1, 5);
    config.host_autolearn.store_path = Some(alias.join("hosts").to_string_lossy().into());
    let owner = ManagedHostPolicy::load(Arc::new(config));
    let path = direct.join("hosts");
    assert!(!path.exists());
    owner
        .write()
        .unwrap()
        .learned_hosts_by_scope
        .entry("default".into())
        .or_default()
        .insert("saved.example".into(), fixture(&[0]));
    let rows = call(&path, json!({"action":"list"}));
    assert_eq!(call(&path, action("forget", &rows["entries"][0]))["status"], "ok");
    drop(owner);
    assert_eq!(call(&path, json!({"action":"list"}))["entries"], json!([]));
}

#[test]
fn store_key_is_stable_for_relative_names_and_missing_directories() {
    let temp = tempfile::tempdir_in(".").unwrap();
    let hostname = "host-actions-key-test.json";
    let current = std::env::current_dir().unwrap().canonicalize().unwrap();
    assert_eq!(store_key(Path::new(hostname)), current.join(hostname));
    let name = temp.path().file_name().unwrap();
    let relative = Path::new(name).join("new").join("ignored").join("..").join("hosts.json");
    let initial = store_key(&relative);
    assert_eq!(initial, temp.path().canonicalize().unwrap().join("new/hosts.json"));
    fs::create_dir(initial.parent().unwrap()).unwrap();
    fs::write(&initial, b"data").unwrap();
    assert_eq!(store_key(&relative), initial);
}

#[test]
fn a_busy_store_does_not_block_an_unrelated_offline_list() {
    let dir = tempfile::tempdir().unwrap();
    let busy = dir.path().join("busy");
    let other = dir.path().join("other");
    let mut config = autolearn_config(1, 5);
    config.host_autolearn.store_path = Some(busy.to_string_lossy().into());
    let _owner = ManagedHostPolicy::load(Arc::new(config));
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::scope(|scope| {
        let store = owners_for(&store_key(&busy));
        let guard = store.lock().unwrap();
        scope.spawn(move || tx.send(call(&other, json!({"action":"list"}))).unwrap());
        let result = rx.recv_timeout(Duration::from_secs(5));
        drop(guard);
        assert_eq!(result.expect("independent store blocked")["entries"], json!([]));
    });
}
