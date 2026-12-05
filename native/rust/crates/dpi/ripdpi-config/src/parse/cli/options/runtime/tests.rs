use std::net::IpAddr;
use std::str::FromStr;

use super::{parse_numeric_addr, seconds_to_millis};

#[test]
fn seconds_to_millis_negative_rejected() {
    assert!(seconds_to_millis("-1").is_err());
}

#[test]
fn seconds_to_millis_valid_values() {
    assert_eq!(seconds_to_millis("1").unwrap(), 1000);
    assert_eq!(seconds_to_millis("0.5").unwrap(), 500);
    assert_eq!(seconds_to_millis("0").unwrap(), 0);
}

#[test]
fn seconds_to_millis_non_numeric_rejected() {
    assert!(seconds_to_millis("abc").is_err());
}

#[test]
fn seconds_to_millis_rejects_non_finite_and_overflow() {
    for value in ["NaN", "inf", "-inf", "4294968"] {
        assert!(seconds_to_millis(value).is_err(), "{value} must be rejected");
    }
}

#[test]
fn parse_numeric_addr_ipv6_bracket_forms() {
    let (ip, port) = parse_numeric_addr("[::1]:8080").unwrap();
    assert_eq!(ip, IpAddr::from_str("::1").unwrap());
    assert_eq!(port, Some(8080));

    let (ip, port) = parse_numeric_addr("[::1]").unwrap();
    assert_eq!(ip, IpAddr::from_str("::1").unwrap());
    assert_eq!(port, None);

    let (ip, port) = parse_numeric_addr("192.168.1.1:80").unwrap();
    assert_eq!(ip, IpAddr::from_str("192.168.1.1").unwrap());
    assert_eq!(port, Some(80));
}
