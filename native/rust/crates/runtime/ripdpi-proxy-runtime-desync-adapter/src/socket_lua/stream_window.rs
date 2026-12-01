use std::net::SocketAddr;

use ripdpi_protocol_detect::{
    XMPP_PREFIX_LIMIT, XmppPrefix, after_xmpp_features, classify_xmpp_prefix, tcp_prefix_pending, xmpp_stream_tail,
};
use ripdpi_strategy_config::ProtocolName;
use ripdpi_strategy_trait::{Dissect, L7Protocol, XmppDissect};

use super::dissect_payload;

#[derive(Default, PartialEq, Eq)]
enum Phase {
    #[default]
    Initial,
    Xmpp,
    XmppReceiver,
    Closed,
}

#[derive(Default)]
pub(super) struct StreamWindow {
    phase: Phase,
    prefix: Vec<u8>,
}

impl StreamWindow {
    pub(super) fn dissect(
        &mut self,
        src: SocketAddr,
        dst: SocketAddr,
        payload: &[u8],
        inspect_http: bool,
    ) -> (Dissect, Option<ProtocolName>, Option<String>) {
        if self.phase == Phase::Closed || payload.is_empty() {
            return dissect_payload(src, dst, true, payload, None, false);
        }

        let mut prefix = std::mem::take(&mut self.prefix);
        let head = if prefix.is_empty() {
            payload
        } else {
            let count = payload.len().min(XMPP_PREFIX_LIMIT - prefix.len());
            prefix.extend_from_slice(&payload[..count]);
            &prefix
        };
        let (result, pending) = if self.phase == Phase::Initial {
            let result = dissect_payload(src, dst, true, payload, Some(head), inspect_http);
            let pending = result.0.proto == L7Protocol::Unknown && tcp_prefix_pending(head);
            (result, pending)
        } else {
            let mut result = dissect_payload(src, dst, true, payload, None, false);
            let stage =
                if self.phase == Phase::XmppReceiver { after_xmpp_features(head) } else { classify_xmpp_prefix(head) };
            if let XmppPrefix::Stage(stage) = stage
                && !(self.phase == Phase::XmppReceiver && stage == XmppDissect::StartTls)
            {
                result.0.proto = L7Protocol::Xmpp(stage);
            }
            (result, stage == XmppPrefix::Incomplete)
        };

        match result.0.proto {
            L7Protocol::Xmpp(XmppDissect::Stream) => {
                self.phase = Phase::Xmpp;
                if let Some(tail) = xmpp_stream_tail(head) {
                    match classify_xmpp_prefix(tail) {
                        XmppPrefix::Stage(XmppDissect::Features) => self.phase = Phase::XmppReceiver,
                        XmppPrefix::Incomplete => self.prefix.extend_from_slice(tail),
                        _ => {}
                    }
                }
            }
            L7Protocol::Xmpp(XmppDissect::Features) => self.phase = Phase::XmppReceiver,
            _ if pending => {
                if prefix.is_empty() {
                    prefix.extend_from_slice(payload);
                }
                self.prefix = prefix;
            }
            L7Protocol::Unknown if self.phase != Phase::Initial => {}
            _ => self.phase = Phase::Closed,
        }
        result
    }
}
