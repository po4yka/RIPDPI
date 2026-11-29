"""Check full upstream Lua loading and offline native helpers with interception off."""

import argparse
import os
from pathlib import Path
import subprocess
import re
import json
import tempfile


LIBRARIES = ("zapret-lib", "zapret-antidpi", "zapret-auto", "zapret-obfs", "zapret-pcap", "zapret-tests")
OFFLINE_TESTS = ("test_crypto", "test_bin", "test_time", "test_gzip", "test_ipstr", "test_dissect", "test_csum", "test_resolve", "test_ifaddrs", "test_timer")


def upstream_abi_probe():
    upstream = Path(__file__).resolve().parents[1] / "upstream"
    source = (upstream / "nfq2/lua.c").read_text()
    source = re.sub(r"/\*.*?\*/|//[^\n]*", "", source, flags=re.S)
    # Android and the host probe use the Linux registration branch.
    source = re.sub(r"#ifdef __linux__\s*(.*?)#elif defined\(BSD\).*?#endif", r"\1", source, flags=re.S)
    checks = []
    counts = {}
    for table, kind in (("lfunc", "function"), ("cuint", "number"), ("cstr", "string"), ("cbool", "boolean")):
        body = source.split(table + "[] = {", 1)[1].split("};", 1)[0]
        names = sorted(set(re.findall(r'\{"([\w]+)"\s*,', body)))
        counts[table] = len(names)
        checks.extend(f"assert(type(_G[{json.dumps(name)}])=={json.dumps(kind)},{json.dumps(name)})" for name in names)
    functions = sorted({name for file in (upstream / "lua").glob("*.lua")
                        for name in re.findall(r"^function ([A-Za-z_]\w*)\s*\(", file.read_text(), re.M)})
    checks.extend(f"assert(type(_G[{json.dumps(name)}])=='function',{json.dumps(name)})" for name in functions)
    checks.append("assert(NFQWS2_COMPAT_VER==6 and DEFAULT_MSS==1220 and VERDICT_MASK==3 and VERDICT_PRESERVE_NEXT==4)")
    if counts["lfunc"] != 101 or len(functions) != 235:
        raise RuntimeError(f"Pinned ABI inventory changed: {counts}, Lua functions={len(functions)}")
    print(f"Pinned ABI: {counts}, Lua functions={len(functions)}", flush=True)
    return ";".join(checks)


def check_managed_file_access(binary, app_uid):
    if os.geteuid() != 0 or app_uid <= 0:
        raise ValueError("managed startup smoke requires root and a non-root app UID")
    with tempfile.TemporaryDirectory(prefix="nfqws2-managed-") as private:
        directory = Path(private)
        (directory / "hosts.txt").write_text("example.test\n")
        (directory / "ips.txt").write_text("192.0.2.0/24\n")
        (directory / "blob.bin").write_bytes(b"managed startup test")
        for path in directory.iterdir():
            os.chown(path, app_uid, -1)
            path.chmod(0o600)
        restricted = directory / "restricted.bin"
        restricted.write_bytes(b"private test fixture")
        restricted.chmod(0o600)
        os.chown(directory, app_uid, -1)
        env = {**os.environ, "RIPDPI_NFQWS2_MANAGED": "1"}

        def run(*flags):
            return subprocess.run(
                [str(binary), *flags, "--qnum=23145"], env=env, text=True, capture_output=True, timeout=45,
            )

        uid = f"--uid={app_uid}"
        chdir = f"--chdir={directory}"
        out_of_order = run(chdir, "--hostlist-auto=unexpected.txt", uid, "--dry-run")
        if out_of_order.returncode != 1 or (directory / "unexpected.txt").exists():
            raise RuntimeError("managed startup admitted file options before its UID")
        accepted = run(uid, chdir, "--hostlist=hosts.txt", "--ipset=ips.txt", "--hostlist-auto=learned.txt",
                       "--blob=managed:@blob.bin", "--dry-run")
        if accepted.returncode or (directory / "learned.txt").stat().st_uid != app_uid:
            raise RuntimeError(f"managed startup rejected ordinary app files: {accepted.stdout}{accepted.stderr}")
        denied = run(uid, chdir, "--blob=restricted:@restricted.bin", "--dry-run")
        if denied.returncode != 1:
            raise RuntimeError("managed startup did not refuse a root-only file")
        print("PASS: managed startup scopes file access to the app UID", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--managed-start-uid", type=int, help="Run the managed file-access smoke as this app UID")
    args = parser.parse_args()
    binary = args.binary.resolve()
    lua = args.assets.resolve() / "zapret2/lua"
    init = [f"--lua-init=@{lua / (name + '.lua')}" for name in LIBRARIES]
    cases = (
        ("version", ["--version"]),
        ("native-argv", ["--dry-run", "--qnum=23145", "--filter-tcp=443", "--lua-desync=multisplit:pos=1,midsld"]),
        ("offline-lua", ["--intercept=0", *init, "--lua-init=" + upstream_abi_probe() + ";" + ";".join(name + "()" for name in OFFLINE_TESTS) + ";print('RIPDPI_NFQWS2_OFFLINE_OK')"]),
    )
    for name, flags in cases:
        print(f"=== {name} ===", flush=True)
        result = subprocess.run([str(binary), *flags], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=45)
        print(result.stdout, end="", flush=True)
        if result.returncode:
            raise RuntimeError(f"{name} failed with exit {result.returncode}")
        if name == "offline-lua" and "RIPDPI_NFQWS2_OFFLINE_OK" not in result.stdout:
            raise RuntimeError("Offline Lua completion marker missing")
    print(f"PASS: {len(cases)} process checks, {len(LIBRARIES)} upstream libraries, {len(OFFLINE_TESTS)} offline test groups")
    if args.managed_start_uid is not None:
        check_managed_file_access(binary, args.managed_start_uid)


if __name__ == "__main__":
    main()
