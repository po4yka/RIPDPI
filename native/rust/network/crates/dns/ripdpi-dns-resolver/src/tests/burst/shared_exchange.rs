use super::super::*;
use hickory_proto::rr::RecordType;
use tokio::net::TcpListener as AsyncListener;
use tokio::task::JoinHandle;
use tokio::time::timeout;

const LIMIT: Duration = Duration::from_secs(3);
const RESOLVER_TIMEOUT: Duration = Duration::from_secs(30);

fn query(id: u16, kind: RecordType) -> Vec<u8> {
    let mut bytes = build_query_for_type("shared.test", kind);
    bytes[..2].copy_from_slice(&id.to_be_bytes());
    bytes
}

fn lookup(resolver: &EncryptedDnsResolver, query: Vec<u8>) -> JoinHandle<Result<Vec<u8>, EncryptedDnsError>> {
    let resolver = resolver.clone();
    tokio::spawn(async move { resolver.exchange(&query).await })
}

/// # Cancel safety:
/// cancel-safe: a cancelled accept leaves the listener active. An accepted socket has a bounded read timeout.
async fn receive(listener: &AsyncListener) -> (TcpStream, Vec<u8>) {
    let (stream, _) = timeout(LIMIT, listener.accept()).await.expect("upstream request").unwrap();
    tokio::task::spawn_blocking(move || {
        let mut stream = stream.into_std().unwrap();
        stream.set_nonblocking(false).unwrap();
        stream.set_read_timeout(Some(LIMIT)).unwrap();
        let (_, query) = read_http_request(&mut stream);
        (stream, query)
    })
    .await
    .unwrap()
}

fn reply(mut stream: TcpStream, query: &[u8], success: bool) {
    let (status, body) =
        if success { ("200 OK", build_response_with_record(query, 17)) } else { ("500 Error", Vec::new()) };
    write!(
        stream,
        "HTTP/1.1 {status}\r\nContent-Type: application/dns-message\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    )
    .unwrap();
    stream.write_all(&body).unwrap();
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: the fixture owns its listener and each exchange has a bounded deadline.
async fn shared_exchange_returns_each_id_and_retries_after_completion() {
    let listener = AsyncListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
    let resolver = super::super::address_candidates::resolver(listener.local_addr().unwrap().port(), RESOLVER_TIMEOUT);
    for (round, success) in [(0, true), (1, false), (2, true)] {
        let id = 100 + round;
        let leader = lookup(&resolver, query(id, RecordType::A));
        let (stream, request) = receive(&listener).await;
        let second = query(200 + round, RecordType::A);
        let mut follower = Box::pin(resolver.exchange(&second));
        assert!(futures::poll!(&mut follower).is_pending());
        reply(stream, &request, success);
        let (first, second) = timeout(LIMIT, async { tokio::join!(leader, follower) })
            .await
            .expect("one upstream reply must settle both callers");
        let first = first.unwrap();
        if success {
            let first = first.unwrap();
            let second = second.unwrap();
            assert_eq!(&first[..2], &id.to_be_bytes());
            assert_eq!(&second[..2], &(200 + round).to_be_bytes());
            assert_eq!(first[2..], second[2..]);
        } else {
            assert_eq!(first.unwrap_err().to_string(), second.unwrap_err().to_string());
        }
    }
    assert_eq!(listener.into_std().unwrap().accept().unwrap_err().kind(), io::ErrorKind::WouldBlock);
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: the fixture owns the pending client requests and bounds the socket EOF check.
async fn cancelling_one_shared_exchange_waiter_keeps_the_other_and_cancelling_all_closes_upstream() {
    let listener = AsyncListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
    let resolver = super::super::address_candidates::resolver(listener.local_addr().unwrap().port(), RESOLVER_TIMEOUT);
    for keep_follower in [true, false, true] {
        let leader = lookup(&resolver, query(17, RecordType::A));
        let (mut stream, request) = receive(&listener).await;
        let second = query(18, RecordType::A);
        let mut follower = Box::pin(resolver.exchange(&second));
        assert!(futures::poll!(&mut follower).is_pending());
        leader.abort();
        assert!(leader.await.unwrap_err().is_cancelled());
        if keep_follower {
            reply(stream, &request, true);
            let bytes = timeout(LIMIT, follower).await.unwrap().unwrap();
            assert_eq!(&bytes[..2], &18u16.to_be_bytes());
        } else {
            drop(follower);
            tokio::task::spawn_blocking(move || {
                let mut buf = [0];
                match stream.read(&mut buf) {
                    Ok(0) => {}
                    Err(err) if err.kind() == io::ErrorKind::ConnectionReset => {}
                    other => panic!("last waiter must close the upstream request: {other:?}"),
                }
            })
            .await
            .unwrap();
        }
    }
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: dropping the listener closes the fixture and all lookups have a bounded deadline.
async fn independent_sessions_questions_and_edns_requests_each_reach_upstream() {
    let listener = AsyncListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let resolver = super::super::address_candidates::resolver(port, RESOLVER_TIMEOUT);
    let other = super::super::address_candidates::resolver(port, RESOLVER_TIMEOUT);
    let edns = super::with_edns_payload(&query(13, RecordType::A), 1400);
    let calls = [
        lookup(&resolver, query(10, RecordType::A)),
        lookup(&other, query(11, RecordType::A)),
        lookup(&resolver, query(12, RecordType::AAAA)),
        lookup(&resolver, edns),
    ];
    let mut requests = Vec::new();
    for _ in &calls {
        requests.push(receive(&listener).await);
    }
    for (stream, request) in requests {
        reply(stream, &request, true);
    }
    for (call, id) in calls.into_iter().zip(10u16..) {
        let bytes = timeout(LIMIT, call).await.unwrap().unwrap().unwrap();
        assert_eq!(&bytes[..2], &id.to_be_bytes());
    }
}
