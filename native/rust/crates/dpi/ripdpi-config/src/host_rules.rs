use crate::FilterSet;

pub(crate) fn common_suffix_match(host: &str, rule: &str) -> bool {
    if host.len() == rule.len() {
        return host.eq_ignore_ascii_case(rule);
    }
    let Some(start) = host.len().checked_sub(rule.len()) else { return false };
    start > 0 && host.as_bytes()[start - 1] == b'.' && host.as_bytes()[start..].eq_ignore_ascii_case(rule.as_bytes())
}

impl FilterSet {
    pub fn hosts_match(&self, host: &str) -> bool {
        self.host_rule_decision(host) == Some(true)
    }

    pub fn host_rule_decision(&self, host: &str) -> Option<bool> {
        let host = host.trim_end_matches('.');
        let mut best_len = 0;
        let mut decision = None;
        for entry in &self.hosts {
            let (include, rule) = match entry.strip_prefix('!') {
                Some(rule) => (false, rule),
                None => (true, entry.as_str()),
            };
            let exact = rule.strip_prefix('^');
            let name = exact.unwrap_or(rule);
            if name.len() <= best_len || !common_suffix_match(host, name) {
                continue;
            }
            if name.len() == host.len() {
                return Some(include);
            }
            if exact.is_none() {
                best_len = name.len();
                decision = Some(include);
            }
        }
        decision
    }
}
