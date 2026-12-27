use local_network_fixture::TrojanLoopback;

fn main() {
    let mut args = std::env::args().skip(1);
    let (Some(password), Some(pem_path)) = (args.next(), args.next()) else {
        eprintln!("usage: trojan_loopback <password> <certificate-pem-output-path>");
        std::process::exit(2);
    };
    let fixture = tokio::runtime::Builder::new_current_thread()
        .build()
        .expect("fixture start runtime")
        .block_on(TrojanLoopback::start(&password))
        .expect("start trojan fixture");
    std::fs::write(&pem_path, fixture.certificate_pem()).expect("write certificate");
    let target =
        if args.next().as_deref() == Some("--udp") { fixture.udp_target_port() } else { fixture.target_port() };
    println!("{} {} {}", fixture.port(), target, fixture.server_name());
    loop {
        std::thread::park();
    }
}
