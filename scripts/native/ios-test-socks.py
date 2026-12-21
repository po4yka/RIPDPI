import socket
import struct
from contextlib import closing


def require(condition, subject):
    if not condition:
        raise ValueError(f"Unexpected {subject}")


def serve(connection):
    with connection.makefile("rb") as control, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as udp:
        connection.settimeout(15)
        version, count = control.read(2)
        require(version == 5 and 0 in control.read(count), "SOCKS greeting")
        connection.sendall(b"\x05\x00")
        request = control.read(10)
        require(request == bytes.fromhex("05030001000000000000"), "UDP ASSOCIATE")
        udp.bind(("127.0.0.1", 0))
        udp.settimeout(15)
        connection.sendall(bytes.fromhex("050000017f000001") + struct.pack("!H", udp.getsockname()[1]))
        packet, peer = udp.recvfrom(1500)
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
        require(packet[:10] == bytes.fromhex("00000001c00002350035"), "SOCKS DNS destination")
        question = b"\x06ripdpi\x04test\x00\x00\x01\x00\x01"
        require(packet[12:] == bytes.fromhex("01000001000000000000") + question, "DNS question")
        header = bytes.fromhex("81800001000100000000")
        answer = bytes.fromhex("c00c000100010000003c0004cb007107")
        udp.sendto(packet[:12] + header + question + answer, peer)
        require(control.read(1) == b"", "data after DNS response")


with closing(socket.create_server(("127.0.0.1", 0))) as listener:
    print(listener.getsockname()[1], flush=True)
    listener.settimeout(900)
    for _ in range(2):
        with listener.accept()[0] as client:
            serve(client)
