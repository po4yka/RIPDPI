use ripdpi_protocol_detect::{
    XMPP_PREFIX_LIMIT, XmppPrefix, after_xmpp_features, classify_l7, classify_xmpp_prefix, xmpp_stream_tail,
};
use ripdpi_strategy_trait::{L7Protocol, XmppDissect};

#[test]
fn reports_the_opening_tag_only_after_its_boundary() {
    for (bytes, stage) in [
        (b"<?xml version = '1.0' encoding='utf-8'?>\r\n<stream:stream to='example.org' xmlns='jabber:client' xmlns:stream='http://etherx.jabber.org/streams'>".as_slice(), XmppDissect::Stream),
        (b" <s:stream xmlns:s='http://etherx.jabber.org/streams'>", XmppDissect::Stream),
        (b"<stream:features>", XmppDissect::Features),
        (b"<s:features xmlns:s='http://etherx.jabber.org/streams'/>", XmppDissect::Features),
        (b"<starttls xmlns = \"urn:ietf:params:xml:ns:xmpp-tls\" />", XmppDissect::StartTls),
        (b"<t:proceed xmlns:t='urn:ietf:params:xml:ns:xmpp-tls'/>", XmppDissect::Proceed),
    ] {
        for end in 0..bytes.len() {
            assert_eq!(classify_xmpp_prefix(&bytes[..end]), XmppPrefix::Incomplete, "prefix {end} of {bytes:?}");
        }
        assert_eq!(classify_l7(bytes, 55000, 5222, false), L7Protocol::Xmpp(stage));
        assert_eq!(classify_l7(bytes, 55000, 5222, true), L7Protocol::Unknown);
    }
}

#[test]
fn rejects_unrelated_xml_without_scanning_its_body() {
    for bytes in [
        b"banner<stream:features>".as_slice(),
        b"<message><starttls xmlns='urn:ietf:params:xml:ns:xmpp-tls'/></message>",
        b"<s:stream xmlns:s='urn:elsewhere'>",
        b"<stream:features xmlns:stream='urn:other'>",
        b"<stream:stream xmlns:stream='http://etherx.jabber.org/streams'/>",
        b"<stream:features-extra>",
        b"<starttls xmlns='unrelated'/>",
        b"<starttls xmlns:='urn:ietf:params:xml:ns:xmpp-tls'/>",
        b"<starttls xmlns='urn:ietf:params:xml:ns:xmpp-tls' xmlns='urn:other'/>",
        b"<starttls note=\" xmlns='urn:ietf:params:xml:ns:xmpp-tls' > \"/>",
        b"<?xml-stylesheet href='sheet'?><stream:features>",
        b"<?xml version='1.0'><stream:features>",
        b"<proceed xmlns=urn:ietf:params:xml:ns:xmpp-tls/>",
    ] {
        assert_eq!(classify_xmpp_prefix(bytes), XmppPrefix::Other, "{bytes:?}");
    }
}

#[test]
fn bounds_the_unfinished_prefix_and_ignores_bytes_after_the_tag() {
    let mut oversized = b"<stream:stream to='".to_vec();
    oversized.resize(XMPP_PREFIX_LIMIT, b'a');
    oversized.extend_from_slice(b"' xmlns:stream='http://etherx.jabber.org/streams'>");
    assert_eq!(classify_xmpp_prefix(&oversized), XmppPrefix::Other);
    let bytes = b"<stream:features lang='>'>\x16\xff";
    assert_eq!(classify_xmpp_prefix(bytes), XmppPrefix::Stage(XmppDissect::Features));
}

#[test]
fn coalesced_stream_retains_the_boundary_before_features() {
    let stream = b"<stream:stream xmlns:stream='http://etherx.jabber.org/streams'>";
    let feature = b"\r\n<stream:features>";
    for size in 0..=feature.len() {
        let joined = [stream.as_slice(), &feature[..size]].concat();
        assert_eq!(xmpp_stream_tail(&joined), Some(&feature[..size]));
    }
    assert_eq!(xmpp_stream_tail(feature), None);
    let large = [stream.as_slice(), &vec![b'x'; XMPP_PREFIX_LIMIT]].concat();
    assert_eq!(xmpp_stream_tail(&large).unwrap().len(), XMPP_PREFIX_LIMIT);
}

#[test]
fn features_close_can_precede_the_next_stage_in_the_same_write() {
    let joined = b" \n</stream:features > \n<proceed xmlns='urn:ietf:params:xml:ns:xmpp-tls'/>";
    for end in 0..joined.len() {
        assert_eq!(after_xmpp_features(&joined[..end]), XmppPrefix::Incomplete, "{end}");
    }
    assert_eq!(after_xmpp_features(joined), XmppPrefix::Stage(XmppDissect::Proceed));
    for other in [
        b"</stream:featuresX><stream:features>".as_slice(),
        b"<ordinary></stream:features><stream:features>",
        b"</foreign:features><stream:features>",
    ] {
        assert_eq!(after_xmpp_features(other), XmppPrefix::Other);
    }
    assert_eq!(after_xmpp_features(b"<stream:features>"), XmppPrefix::Stage(XmppDissect::Features));
}
