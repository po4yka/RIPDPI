use std::net::IpAddr;

use ripdpi_strategy_trait::DiscordDissect;

pub(crate) fn discovery(payload: &[u8]) -> Option<DiscordDissect> {
    let [0, kind, 0, 70, ..] = payload else { return None };
    if payload.len() != 74 {
        return None;
    }
    match kind {
        1 if payload[8..].iter().all(|&byte| byte == 0) => Some(DiscordDissect::Request),
        2 if payload[72..] != [0, 0] => {
            let address = &payload[8..72];
            let end = address.iter().position(|&byte| byte == 0)?;
            std::str::from_utf8(&address[..end]).ok()?.parse::<IpAddr>().ok()?;
            Some(DiscordDissect::Response)
        }
        _ => None,
    }
}
