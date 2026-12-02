use std::collections::BTreeMap;

use ring::digest;
use serde::Deserialize;
use serde_json::{Value, json};

use crate::runtime_policy::now_millis;
use crate::runtime_policy::types::LearnedHostRecord;

#[derive(Deserialize)]
#[serde(tag = "action", rename_all = "lowercase", rename_all_fields = "camelCase", deny_unknown_fields)]
pub(super) enum Request {
    List {
        #[serde(default)]
        query: String,
        after_scope_key: Option<String>,
        after_host: Option<String>,
    },
    Confirm {
        scope_key: String,
        host: String,
        revision: String,
        confirmation: String,
    },
    Forget(Selection),
    Recheck(Selection),
}

#[derive(Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub(super) struct Selection {
    pub scope_key: String,
    pub host: String,
    pub revision: String,
}

pub(super) fn revision(
    fingerprint: &str,
    scope: &str,
    host: &str,
    record: &LearnedHostRecord,
) -> Result<String, &'static str> {
    let bytes = serde_json::to_vec(&(fingerprint, scope, host, record)).map_err(|_| "failed")?;
    let digest = digest::digest(&digest::SHA256, &bytes);
    Ok(digest.as_ref().iter().map(|b| format!("{b:02x}")).collect())
}

pub(super) fn page<'a>(
    scopes: impl Iterator<Item = (&'a String, &'a BTreeMap<String, LearnedHostRecord>)>,
    fingerprint: &str,
    active: Option<&str>,
    query: &str,
    cursor: Option<(&str, &str)>,
) -> Result<Value, &'static str> {
    let query = query.to_ascii_lowercase();
    let mut rows = scopes
        .flat_map(|(scope, hosts)| hosts.iter().map(move |(host, record)| (scope, host, record)))
        .filter(|(scope, host, _)| {
            cursor.is_none_or(|cursor| (scope.as_str(), host.as_str()) > cursor)
                && (host.to_ascii_lowercase().contains(&query) || scope.to_ascii_lowercase().contains(&query))
        });
    let now = now_millis();
    let mut entries = Vec::new();
    let mut last = None;
    for (scope, host, record) in rows.by_ref().take(100) {
        let blocked = record.blocked_until_ms.filter(|until| *until > now);
        let stats: Vec<_> = record
            .group_stats
            .iter()
            .map(|(index, stats)| {
                json!({
                    "groupIndex": index, "successCount": stats.success_count, "failureCount": stats.failure_count,
                    "lastSuccessAtMs": stats.last_success_at_ms, "lastFailureAtMs": stats.last_failure_at_ms,
                    "penaltyUntilMs": stats.penalty_until_ms,
                })
            })
            .collect();
        entries.push(json!({
            "scopeKey": scope, "host": host, "revision": revision(fingerprint, scope, host, record)?,
            "preferredGroups": record.preferred_groups, "groupStats": stats, "updatedAtMs": record.updated_at_ms,
            "blockedUntilMs": blocked, "lastBlockSignal": blocked.and(record.last_block_signal).map(ripdpi_failure_classifier::BlockSignal::as_str),
            "lastBlockProvider": blocked.and(record.last_block_provider.as_ref()),
        }));
        last = Some((scope, host));
    }
    let mut result = json!({"status":"ok", "activeScopeKey":active, "entries":entries});
    if rows.next().is_some()
        && let Some((scope, host)) = last
    {
        result["nextScopeKey"] = json!(scope);
        result["nextHost"] = json!(host);
    }
    Ok(result)
}

pub(super) fn cursor<'a>(
    scope: &'a Option<String>,
    host: &'a Option<String>,
) -> Result<Option<(&'a str, &'a str)>, &'static str> {
    match (scope.as_deref(), host.as_deref()) {
        (None, None) => Ok(None),
        (Some(s), Some(h)) => Ok(Some((s, h))),
        _ => Err("failed"),
    }
}
