#[allow(dead_code)]
pub mod seeds {
    use crate as ripdpi_packets;

    include!(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/rust_packet_seeds.rs"));
}

macro_rules! fixtures {
    ($($name:ident = $path:literal;)*) => {$(
        pub const $name: &[u8; include_bytes!($path).len()] =
            include_bytes!($path);
    )*};
}

fixtures! {
    CURL_AUTO_CLOUDFLARE_COM = "curl_auto_cloudflare_com.bin";
    CURL_TLS12_EXAMPLE_COM = "curl_tls12_example_com.bin";
    CURL_TLS13_EXAMPLE_COM = "curl_tls13_example_com.bin";
    CURL_TLS13_GITHUB_COM = "curl_tls13_github_com.bin";
}

pub mod quic_initial {
    fixtures! {
        ACK_V1 = "quic-initial/ack-v1.bin";
        ACK_V2 = "quic-initial/ack-v2.bin";
        COALESCED_V1 = "quic-initial/coalesced-v1.bin";
        COALESCED_V2 = "quic-initial/coalesced-v2.bin";
        PARTIAL_V1 = "quic-initial/partial-v1.bin";
        PARTIAL_V2 = "quic-initial/partial-v2.bin";
        RFC_CLIENT_HELLO = "quic-initial/rfc-client-hello.bin";
        SHORT_TAIL_V1 = "quic-initial/short-tail-v1.bin";
        SHORT_TAIL_V2 = "quic-initial/short-tail-v2.bin";
        TOKEN_V1 = "quic-initial/token-v1.bin";
        TOKEN_V2 = "quic-initial/token-v2.bin";
    }
}

pub mod quic {
    fixtures! {
        RFC9001_CLIENT_INITIAL = "quic/rfc9001-client-initial.bin";
        RFC9001_RETRY = "quic/rfc9001-retry.bin";
        RFC9001_SERVER_INITIAL_3000 = "quic/rfc9001-server-initial-3000.bin";
        RFC9001_SERVER_INITIAL = "quic/rfc9001-server-initial.bin";
        RFC9369_CLIENT_INITIAL = "quic/rfc9369-client-initial.bin";
        RFC9369_RETRY = "quic/rfc9369-retry.bin";
        RFC9369_SERVER_INITIAL_3000 = "quic/rfc9369-server-initial-3000.bin";
        RFC9369_SERVER_INITIAL = "quic/rfc9369-server-initial.bin";
    }

    pub mod compatible {
        fixtures! {
            V1_GREASE_CLIENT = "quic/compatible/v1-grease-client.bin";
            V1_GREASE_INITIAL = "quic/compatible/v1-grease-initial.bin";
            V1_GREASE_PARTIAL_CLIENT = "quic/compatible/v1-grease-partial-client.bin";
            V1_GREASE_RETRY = "quic/compatible/v1-grease-retry.bin";
            V1_GREASE_UNRELATED_INITIAL = "quic/compatible/v1-grease-unrelated-initial.bin";
            V1_GREASE_UNRELATED_RETRY = "quic/compatible/v1-grease-unrelated-retry.bin";
            V1_V2_CLIENT = "quic/compatible/v1-v2-client.bin";
            V1_V2_GREASE_INITIAL = "quic/compatible/v1-v2-grease-initial.bin";
            V1_V2_GREASE_RETRY = "quic/compatible/v1-v2-grease-retry.bin";
            V1_V2_NO_SNI_CLIENT = "quic/compatible/v1-v2-no-sni-client.bin";
            V1_V2_PARTIAL_CLIENT = "quic/compatible/v1-v2-partial-client.bin";
            V1_V2_POST_RETRY_CLIENT = "quic/compatible/v1-v2-post-retry-client.bin";
            V1_V2_POST_RETRY_SERVER = "quic/compatible/v1-v2-post-retry-server.bin";
            V1_V2_SERVER = "quic/compatible/v1-v2-server.bin";
            V1_V2_UNRELATED_SERVER = "quic/compatible/v1-v2-unrelated-server.bin";
            V2_GREASE_CLIENT = "quic/compatible/v2-grease-client.bin";
            V2_GREASE_INITIAL = "quic/compatible/v2-grease-initial.bin";
            V2_GREASE_PARTIAL_CLIENT = "quic/compatible/v2-grease-partial-client.bin";
            V2_GREASE_RETRY = "quic/compatible/v2-grease-retry.bin";
            V2_GREASE_UNRELATED_INITIAL = "quic/compatible/v2-grease-unrelated-initial.bin";
            V2_GREASE_UNRELATED_RETRY = "quic/compatible/v2-grease-unrelated-retry.bin";
            V2_V1_CLIENT = "quic/compatible/v2-v1-client.bin";
            V2_V1_GREASE_INITIAL = "quic/compatible/v2-v1-grease-initial.bin";
            V2_V1_GREASE_RETRY = "quic/compatible/v2-v1-grease-retry.bin";
            V2_V1_PARTIAL_CLIENT = "quic/compatible/v2-v1-partial-client.bin";
            V2_V1_SERVER = "quic/compatible/v2-v1-server.bin";
        }
    }
}
