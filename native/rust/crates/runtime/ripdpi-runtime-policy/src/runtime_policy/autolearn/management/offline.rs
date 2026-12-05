use std::{
    fs,
    io::{self, Read},
    path::Path,
};

use super::super::store::{MAX_AUTOLEARN_STORE_BYTES, atomic_write};
use super::{Request, cursor, page, revision};
use crate::runtime_policy::{HOST_AUTOLEARN_STORE_VERSION, types::LearnedHostStore};
use serde_json::{Value, json};

pub(super) fn manage(path: &Path, request: Request) -> Result<Value, &'static str> {
    if matches!(request, Request::Confirm { .. }) {
        return Err("stale");
    }
    if matches!(request, Request::Recheck(_)) {
        return Err("unavailable");
    }
    let mut bytes = Vec::new();
    match fs::File::open(path) {
        Ok(f) => {
            f.take(MAX_AUTOLEARN_STORE_BYTES + 1).read_to_end(&mut bytes).map_err(|_| "failed")?;
        }
        Err(e) if e.kind() == io::ErrorKind::NotFound => {
            return match request {
                Request::List { after_scope_key, after_host, .. } => {
                    cursor(&after_scope_key, &after_host)?;
                    Ok(json!({"status":"ok","entries":[]}))
                }
                _ => Err("stale"),
            };
        }
        Err(_) => return Err("failed"),
    }
    if bytes.len() as u64 > MAX_AUTOLEARN_STORE_BYTES {
        return Err("failed");
    }
    let store: LearnedHostStore = serde_json::from_slice(&bytes).map_err(|_| "failed")?;
    if store.version != HOST_AUTOLEARN_STORE_VERSION {
        return Err("failed");
    }
    match request {
        Request::List { query, after_scope_key, after_host } => page(
            store.scopes.iter().flat_map(|(k, v)| v.hosts.iter().map(move |(host, record)| (k, host, record))),
            &store.fingerprint,
            None,
            &query,
            cursor(&after_scope_key, &after_host)?,
        ),
        Request::Forget(row) => {
            let scope = store.scopes.get(&row.scope_key).ok_or("stale")?;
            let record = scope.hosts.get(&row.host).ok_or("stale")?;
            if revision(&store.fingerprint, &row.scope_key, &row.host, record)? != row.revision {
                return Err("stale");
            }
            let mut document: Value = serde_json::from_slice(&bytes).map_err(|_| "failed")?;
            let scopes = document["scopes"].as_object_mut().ok_or("failed")?;
            let scope = scopes.get_mut(&row.scope_key).and_then(Value::as_object_mut).ok_or("failed")?;
            let hosts = scope.get_mut("hosts").and_then(Value::as_object_mut).ok_or("failed")?;
            hosts.remove(&row.host);
            if hosts.is_empty() && scope.len() == 1 {
                scopes.remove(&row.scope_key);
            }
            atomic_write(path, &serde_json::to_vec(&document).map_err(|_| "failed")?).map_err(|_| "failed")?;
            Ok(json!({"status":"ok"}))
        }
        Request::Recheck(_) | Request::Confirm { .. } => unreachable!(),
    }
}
