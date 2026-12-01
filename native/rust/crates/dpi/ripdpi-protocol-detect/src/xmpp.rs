use ripdpi_strategy_trait::XmppDissect;

pub const XMPP_PREFIX_LIMIT: usize = 4096;

#[derive(Debug, PartialEq, Eq)]
pub enum XmppPrefix {
    Stage(XmppDissect),
    Incomplete,
    Other,
}

const STREAM_NS: &[u8] = b"http://etherx.jabber.org/streams";
const TLS_NS: &[u8] = b"urn:ietf:params:xml:ns:xmpp-tls";

pub fn classify_xmpp_prefix(payload: &[u8]) -> XmppPrefix {
    prefix_status(parse_stage(bounded(payload)), payload.len())
}

pub fn xmpp_stream_tail(payload: &[u8]) -> Option<&[u8]> {
    let prefix = bounded(payload);
    let (stage, tail) = parse_stage(prefix).ok()?;
    (stage == XmppDissect::Stream).then(|| &payload[prefix.len() - tail.len()..])
}

pub fn after_xmpp_features(payload: &[u8]) -> XmppPrefix {
    let mut input = whitespace(bounded(payload));
    if input.starts_with(b"</") {
        let close = token(&mut input, b"</stream:features").and_then(|()| {
            input = whitespace(input);
            token(&mut input, b">")
        });
        if let Err(status) = close {
            return prefix_status(Err(status), payload.len());
        }
    }
    prefix_status(parse_stage(input), payload.len())
}

fn bounded(input: &[u8]) -> &[u8] {
    &input[..input.len().min(XMPP_PREFIX_LIMIT)]
}

fn prefix_status(result: Result<(XmppDissect, &[u8]), XmppPrefix>, input_len: usize) -> XmppPrefix {
    match result {
        Ok((stage, _)) => XmppPrefix::Stage(stage),
        Err(XmppPrefix::Incomplete) if input_len >= XMPP_PREFIX_LIMIT => XmppPrefix::Other,
        Err(status) => status,
    }
}

fn parse_stage(mut input: &[u8]) -> Result<(XmppDissect, &[u8]), XmppPrefix> {
    input = whitespace(input);
    if input.starts_with(b"<?") {
        token(&mut input, b"<?xml")?;
        let (name, version) = attribute(&mut input)?;
        if name != b"version" || version != b"1.0" {
            return Err(XmppPrefix::Other);
        }
        while !whitespace(input).starts_with(b"?") {
            let (name, value) = attribute(&mut input)?;
            if !(name == b"encoding" && value.eq_ignore_ascii_case(b"UTF-8")
                || name == b"standalone" && matches!(value, b"yes" | b"no"))
            {
                return Err(XmppPrefix::Other);
            }
        }
        input = whitespace(input);
        token(&mut input, b"?>")?;
        input = whitespace(input);
    }
    token(&mut input, b"<")?;
    let name = xml_name(&mut input)?;
    let (prefix, local) =
        name.iter().position(|&c| c == b':').map_or((&[][..], name), |i| (&name[..i], &name[i + 1..]));
    let stage = match local {
        b"stream" => XmppDissect::Stream,
        b"features" => XmppDissect::Features,
        b"starttls" => XmppDissect::StartTls,
        b"proceed" => XmppDissect::Proceed,
        _ => return Err(XmppPrefix::Other),
    };
    let mut binding = None;
    loop {
        let next = whitespace(input);
        if next.starts_with(b"/>") || next.starts_with(b">") {
            if stage == XmppDissect::Stream && next.starts_with(b"/>") {
                return Err(XmppPrefix::Other);
            }
            input = &next[if next[0] == b'/' { 2 } else { 1 }..];
            break;
        }
        if next == b"/" {
            return Err(XmppPrefix::Incomplete);
        }
        let (key, value) = attribute(&mut input)?;
        let binds_prefix =
            if prefix.is_empty() { key == b"xmlns" } else { key.strip_prefix(b"xmlns:") == Some(prefix) };
        if binds_prefix && binding.replace(value).is_some() {
            return Err(XmppPrefix::Other);
        }
    }
    let valid = match stage {
        XmppDissect::Stream => binding == Some(STREAM_NS),
        XmppDissect::Features => binding == Some(STREAM_NS) || (binding.is_none() && prefix == b"stream"),
        XmppDissect::StartTls | XmppDissect::Proceed => binding == Some(TLS_NS),
    };
    valid.then_some((stage, input)).ok_or(XmppPrefix::Other)
}

fn attribute<'a>(input: &mut &'a [u8]) -> Result<(&'a [u8], &'a [u8]), XmppPrefix> {
    if !is_space(*input.first().ok_or(XmppPrefix::Incomplete)?) {
        return Err(XmppPrefix::Other);
    }
    *input = whitespace(input);
    let name = xml_name(input)?;
    *input = whitespace(input);
    token(input, b"=")?;
    *input = whitespace(input);
    let (&quote, rest) = input.split_first().ok_or(XmppPrefix::Incomplete)?;
    if !matches!(quote, b'\'' | b'"') {
        return Err(XmppPrefix::Other);
    }
    let end =
        rest.iter().position(|&c| c == quote || c == b'<' || (c < 32 && !is_space(c))).ok_or(XmppPrefix::Incomplete)?;
    if rest[end] != quote {
        return Err(XmppPrefix::Other);
    }
    *input = &rest[end + 1..];
    Ok((name, &rest[..end]))
}

fn xml_name<'a>(input: &mut &'a [u8]) -> Result<&'a [u8], XmppPrefix> {
    let first = *input.first().ok_or(XmppPrefix::Incomplete)?;
    if !first.is_ascii_alphabetic() && first != b'_' {
        return Err(XmppPrefix::Other);
    }
    let len = input
        .iter()
        .position(|&c| !c.is_ascii_alphanumeric() && !matches!(c, b':' | b'_' | b'-' | b'.'))
        .ok_or(XmppPrefix::Incomplete)?;
    let (name, rest) = input.split_at(len);
    *input = rest;
    Ok(name)
}

fn token(input: &mut &[u8], expected: &[u8]) -> Result<(), XmppPrefix> {
    if let Some(rest) = input.strip_prefix(expected) {
        *input = rest;
        Ok(())
    } else if expected.starts_with(input) {
        Err(XmppPrefix::Incomplete)
    } else {
        Err(XmppPrefix::Other)
    }
}

fn is_space(c: u8) -> bool {
    matches!(c, b' ' | b'\t' | b'\n' | b'\r')
}

fn whitespace(input: &[u8]) -> &[u8] {
    &input[input.iter().position(|&c| !is_space(c)).unwrap_or(input.len())..]
}
