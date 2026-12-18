use super::*;
use std::net::Ipv6Addr;
use std::sync::mpsc;
use std::time::Instant;

pub(super) fn resolver(port: u16, timeout: Duration) -> EncryptedDnsResolver {
    let mut endpoint = dot_fixture_endpoint(port);
    endpoint.protocol = EncryptedDnsProtocol::Doh;
    endpoint.host = "127.0.0.1".into();
    endpoint.tls_server_name = None;
    endpoint.doh_url = Some(format!("http://127.0.0.1:{port}/dns-query"));
    EncryptedDnsResolver::with_timeout(endpoint, EncryptedDnsTransport::Direct, timeout).unwrap()
}

fn receive_requests(listener: TcpListener) -> Vec<(TcpStream, Message)> {
    (0..2)
        .map(|_| {
            let (mut stream, _) = listener.accept().unwrap();
            let (_, bytes) = read_http_request(&mut stream);
            (stream, Message::from_vec(&bytes).unwrap())
        })
        .collect()
}

fn lookup(stalled_family: Option<RecordType>, dns_timeout: Duration, budget: Duration) -> Vec<IpAddr> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let port = listener.local_addr().unwrap().port();
    let (done, release) = mpsc::channel();
    let server = thread::spawn(move || {
        let requests = receive_requests(listener);
        for (stream, request) in &requests {
            let mut stream = stream;
            let question = &request.queries[0];
            if Some(question.query_type) == stalled_family {
                continue;
            }
            let mut reply = Message::response(request.metadata.id, OpCode::Query);
            reply.add_query(question.clone());
            for n in [20, 10, 20] {
                let data = match question.query_type {
                    RecordType::A => RData::A(A(Ipv4Addr::new(192, 0, 2, n))),
                    RecordType::AAAA => RData::AAAA(AAAA(Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, n.into()))),
                    other => panic!("unexpected query {other}"),
                };
                reply.add_answer(Record::from_rdata(question.name.clone(), 60, data));
            }
            let body = reply.to_vec().unwrap();
            write!(stream, "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).unwrap();
            stream.write_all(&body).unwrap();
        }
        release.recv_timeout(Duration::from_secs(5)).unwrap();
    });
    let resolver = resolver(port, dns_timeout);
    let v4 = build_query_for_type("fixture.test", RecordType::A);
    let v6 = build_query_for_type("fixture.test", RecordType::AAAA);
    let result =
        resolver.resolve_address_candidates_blocking(&v4, Some(&v6), Instant::now() + budget, &|| false).unwrap();
    done.send(()).unwrap();
    server.join().unwrap();
    result
}

#[test]
fn candidate_lookup_interleaves_unique_addresses_in_dns_order() {
    assert_eq!(
        lookup(None, Duration::from_secs(4), Duration::from_secs(4)),
        ["192.0.2.20", "2001:db8::14", "192.0.2.10", "2001:db8::a"].map(|s| s.parse::<IpAddr>().unwrap())
    );
}

#[test]
fn candidate_lookup_keeps_answer_when_other_family_times_out() {
    assert_eq!(
        lookup(Some(RecordType::AAAA), Duration::from_millis(750), Duration::from_secs(4)),
        ["192.0.2.20", "192.0.2.10"].map(|s| s.parse::<IpAddr>().unwrap())
    );
    assert_eq!(
        lookup(Some(RecordType::A), Duration::from_millis(750), Duration::from_secs(4)),
        ["2001:db8::14", "2001:db8::a"].map(|s| s.parse::<IpAddr>().unwrap())
    );
}

#[test]
fn candidate_lookup_cancels_both_pending_exchanges() {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let resolver = resolver(listener.local_addr().unwrap().port(), Duration::from_secs(3));
    let (received, ready) = mpsc::channel();
    let server = thread::spawn(move || {
        let requests = receive_requests(listener);
        received.send(()).unwrap();
        for (mut stream, _) in requests {
            stream.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
            assert_eq!(stream.read(&mut [0]).unwrap(), 0, "cancellation closes each exchange");
        }
    });
    let cancelled = std::cell::Cell::new(false);
    let should_cancel = || {
        if ready.try_recv().is_ok() {
            cancelled.set(true);
        }
        cancelled.get()
    };
    let v4 = build_query_for_type("fixture.test", RecordType::A);
    let v6 = build_query_for_type("fixture.test", RecordType::AAAA);
    let err = resolver
        .resolve_address_candidates_blocking(&v4, Some(&v6), Instant::now() + Duration::from_secs(3), &should_cancel)
        .unwrap_err();
    assert!(err.to_string().contains("cancelled"), "{err}");
    drop(resolver);
    server.join().unwrap();
}

#[test]
fn handshake_deadline_keeps_the_answer_from_the_ready_family() {
    let start = Instant::now();
    let addresses = lookup(Some(RecordType::AAAA), Duration::from_secs(4), Duration::from_millis(250));
    assert_eq!(addresses, ["192.0.2.20", "192.0.2.10"].map(|s| s.parse::<IpAddr>().unwrap()));
    assert!(start.elapsed() < Duration::from_secs(2));
}
