use std::net::IpAddr;

use crate::{ConfigError, DesyncGroup, HOST_AUTOLEARN_DEFAULT_STORE_FILE, RuntimeConfig, StartupEnv, TcpChainStepKind};

pub(super) struct CliState {
    pub config: RuntimeConfig,
    pub read_bytes: fn(&str) -> Result<Vec<u8>, ConfigError>,
    pub all_limited: bool,
    pub current_group_index: usize,
}

impl CliState {
    pub(super) fn new(startup: &StartupEnv) -> Self {
        let mut config = RuntimeConfig::default();
        if let Some(port) = &startup.ss_local_port {
            config.network.listen.listen_port = port.parse().unwrap_or_default();
            config.network.shadowsocks = true;
            if startup.protect_path_present {
                config.process.protect_path = Some("protect_path".to_owned());
            }
        }

        Self { config, read_bytes: crate::file_or_inline_bytes, all_limited: true, current_group_index: 0 }
    }

    pub(super) fn group(&mut self) -> &mut DesyncGroup {
        self.config.groups.get_mut(self.current_group_index).expect("current group exists")
    }

    pub(super) fn add_current_group(&mut self) -> Result<(), ConfigError> {
        add_group(&mut self.config.groups)?;
        self.current_group_index = self.config.groups.len() - 1;
        Ok(())
    }

    pub(super) fn finish(mut self) -> Result<RuntimeConfig, ConfigError> {
        if self.all_limited {
            add_group(&mut self.config.groups)?;
        }
        if !matches!(self.config.network.listen.bind_ip, IpAddr::V6(_)) {
            self.config.network.ipv6 = false;
        }
        if self.config.host_autolearn.enabled && self.config.host_autolearn.store_path.is_none() {
            self.config.host_autolearn.store_path = Some(HOST_AUTOLEARN_DEFAULT_STORE_FILE.to_owned());
        }
        validate_seqovl_terminal(self.config)
    }
}

fn add_group(groups: &mut Vec<DesyncGroup>) -> Result<&mut DesyncGroup, ConfigError> {
    if groups.len() >= 64 {
        return Err(ConfigError::invalid("groups", Some("too many groups")));
    }
    groups.push(DesyncGroup::new(groups.len()));
    Ok(groups.last_mut().expect("new group"))
}

fn validate_seqovl_terminal(config: RuntimeConfig) -> Result<RuntimeConfig, ConfigError> {
    for group in &config.groups {
        if let Some(index) = group.actions.tcp_chain.iter().position(|step| step.kind() == TcpChainStepKind::SeqOverlap)
            && group.actions.tcp_chain[index + 1..].iter().any(|step| !step.kind().is_tls_prelude())
        {
            return Err(ConfigError::invalid("--seqovl", Some("seqovl must be the last tcp send step")));
        }
    }
    Ok(config)
}
