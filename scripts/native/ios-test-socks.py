import re
import select
import socket
import subprocess
import struct
from contextlib import closing


def require(condition, subject):
    if not condition:
        raise ValueError(f"Unexpected {subject}")


def serve(connection, scenario=None):
    with connection.makefile("rb") as control, socket.socket(connection.family, socket.SOCK_DGRAM) as udp:
        connection.settimeout(15)
        version, count = control.read(2)
        require(version == 5 and 0 in control.read(count), "SOCKS greeting")
        connection.sendall(b"\x05\x00")
        request = control.read(10)
        host = connection.getsockname()[0]
        ipv6 = connection.family == socket.AF_INET6
        reply = bytes([5, 0, 0, 4 if ipv6 else 1]) + socket.inet_pton(connection.family, host)
        if request == bytes.fromhex("05010001c000020501bb"):
            connection.sendall(reply + struct.pack("!H", connection.getsockname()[1]) + b"ripdpi")
            require(control.read(1) == b"", "data after CONNECT")
            return
        if ipv6:
            request += control.read(12)
        require(request == bytes([5, 3, 0, 4 if ipv6 else 1]) + bytes(18 if ipv6 else 6), "UDP ASSOCIATE")
        if scenario == "denied":
            connection.sendall(bytes.fromhex("05020001000000000000"))
            return
        if scenario == "mismatch":
            connection.sendall(bytes.fromhex("050000017f000002ffff"))
            return
        if scenario == "setup-timeout":
            require(control.read(1) == b"", "control after setup timeout")
            return
        if scenario == "malformed":
            connection.sendall(bytes.fromhex("04000001"))
            return
        udp.bind((host, 0))
        udp.settimeout(15)
        connection.sendall(reply + struct.pack("!H", udp.getsockname()[1]))
        packet, peer = udp.recvfrom(1500)
        require(peer[0] == host, "UDP peer")
        echo = bytes.fromhex("00000001c00002050007")
        if packet.startswith(echo):
            for index in range(1024):
                if index:
                    packet, source = udp.recvfrom(1500)
                    require(source == peer, "UDP source")
                require(len(packet) == 1210 and packet[:12] == echo + struct.pack("!H", index), "echo")
                udp.sendto(packet, peer)
            require(control.read(1) == b"", "data after UDP echo")
            return
        ipv4_dns = bytes.fromhex("00000001c00002350035")
        ipv6_dns = bytes.fromhex("00000004") + socket.inet_pton(socket.AF_INET6, "2001:db8::53") + bytes.fromhex("0035")
        require(packet.startswith((ipv4_dns, ipv6_dns)), "SOCKS DNS destination")
        prefix = packet[:len(ipv6_dns if packet.startswith(ipv6_dns) else ipv4_dns) + 2]
        question = b"\x06ripdpi\x04test\x00\x00\x01\x00\x01"
        require(packet[len(prefix):] == bytes.fromhex("01000001000000000000") + question, "DNS question")
        if scenario == "closed":
            return
        if scenario == "dns-timeout":
            require(control.read(1) == b"", "control after DNS timeout")
            return
        if scenario in ("servfail", "refused"):
            code = 2 if scenario == "servfail" else 5
            udp.sendto(prefix + struct.pack("!5H", 0x8180 | code, 1, 0, 0, 0) + question, peer)
            require(control.read(1) == b"", "control after DNS error")
            return
        header = bytes.fromhex("81800001000100000000")
        answer = bytes.fromhex("c00c000100010000003c0004cb007107")
        udp.sendto(prefix + header + question + answer, peer)
        require(control.read(1) == b"", "data after DNS response")


def local_ipv4():
    interfaces = subprocess.check_output(["/sbin/ifconfig", "-a"], text=True)
    for interface in re.split(r"(?m)^(?=\w+:)", interfaces):
        if re.match(r"en\d+: .*<[^>]*\bUP\b", interface):
            ip = re.search(r"\binet ([0-9.]+) ", interface)
            if ip and not ip[1].startswith(("127.", "169.254.")):
                return ip[1]
    raise RuntimeError("An active Ethernet or Wi-Fi IPv4 address is required")


with closing(socket.create_server((local_ipv4(), 0))) as remote, closing(
    socket.create_server(("127.0.0.1", 0))
) as loopback, closing(socket.create_server(("127.0.0.1", 0))) as failures, closing(
    socket.create_server(("::1", 0), family=socket.AF_INET6)
) as ipv6:
    print(*remote.getsockname(), loopback.getsockname()[1], failures.getsockname()[1], ipv6.getsockname()[1], flush=True)
    cases = ["denied", "mismatch", "setup-timeout", "malformed", "closed", "dns-timeout", "servfail", "refused"]
    for _ in range(7 + len(cases)):
        listeners, _, _ = select.select([remote, loopback, failures, ipv6], [], [], 900)
        require(listeners, "timeout waiting for SOCKS connection")
        with listeners[0].accept()[0] as client:
            require(client.getpeername()[0] == client.getsockname()[0], "TCP peer")
            serve(client, cases.pop(0) if listeners[0] is failures else None)
