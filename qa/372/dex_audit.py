"""Check app-owned method/field IDs against definitions across all standard APK DEX files.
Inherited calls leaving the APK hierarchy are reported separately for platform resolution.
This does not check opcode/access compatibility or replace ART runtime verification.
"""
import re
import struct
import sys
import zipfile

PREFIX = "Lcom/nuvio/"
DOWNLOADS = PREFIX + "app/features/downloads/"
REQUIRED = {
    DOWNLOADS + "AndroidDownloadScheduler;": {
        "activeWorkerCount", "cancelOwnership", "deferExecution", "hasExecutionOwner", "ownsGeneration"
    },
    DOWNLOADS + "DownloadItem;": {"getOfflineSkip"},
}


def scan(data, parents, definitions, references):
    if data[:4] != b"dex\n" or int(data[4:7]) > 40:
        raise ValueError("Expected standard standalone DEX through version 040")

    def uint(off):
        return struct.unpack_from("<I", data, off)[0]

    def table(off, size):
        count, start = struct.unpack_from("<II", data, off)
        return range(start, start + count * size, size)

    def leb(off):
        value = 0
        for shift in range(0, 35, 7):
            b = data[off]
            off += 1
            value |= (b & 127) << shift
            if b < 128:
                return value, off
        raise ValueError("Invalid ULEB128")

    strings = []
    for off in table(56, 4):
        pos = leb(uint(off))[1]
        strings.append(data[pos:data.index(b'\0', pos)].replace(b"\xc0\x80", b"\x00").decode("utf8", "surrogatepass"))
    types = [strings[uint(off)] for off in table(64, 4)]

    def type_list(off):
        if not off:
            return []
        return [types[i] for i in struct.unpack_from(f"<{uint(off)}H", data, off + 4)]

    protos = ["(" + "".join(type_list(uint(i+8))) + ")" + types[uint(i+4)] for i in table(72, 12)]
    members = []
    for offset, signatures in [(80, types), (88, protos)]:
        ids = []
        for off in table(offset, 8):
            owner, sig, name = struct.unpack_from("<HHI", data, off)
            entry = (types[owner], strings[name], signatures[sig])
            ids.append(entry)
            if entry[0].startswith(PREFIX):
                references.add(entry)
        members.append(ids)

    for off in table(96, 32):
        owner = types[uint(off)]
        if owner in parents:
            raise ValueError(f"Duplicate class {owner}")
        base = uint(off+8)
        parents[owner] = ([] if base == 0xffffffff else [types[base]]) + type_list(uint(off+12))
        pos = uint(off+24)
        if not pos:
            continue
        sizes = []
        for _ in range(4):
            count, pos = leb(pos)
            sizes.append(count)
        for kind, count in enumerate(sizes):
            index = 0
            for _ in range(count):
                delta, pos = leb(pos)
                index += delta
                _, pos = leb(pos)
                if kind >= 2:
                    _, pos = leb(pos)
                if owner.startswith(PREFIX):
                    definitions.add(members[kind // 2][index])


def audit(path, classpath=None):
    parents, definitions, references = {}, set(), set()
    with zipfile.ZipFile(path) as apk:
        dex = [n for n in apk.namelist() if n.endswith(".dex")]
        if not dex:
            raise ValueError("No DEX")
        for name in dex:
            scan(apk.read(name), parents, definitions, references)
    if classpath:
        from classpath_members import add_dependencies
        print("Pre-package classpath resolution only")
        add_dependencies(classpath, parents, definitions, references)
    errors, external = set(), set()
    for owner, names in REQUIRED.items():
        for name in names:
            if not any(o == owner and n == name for o, n, _ in definitions):
                errors.add((owner, name, "missing stable definition"))
    for owner, name, sig in references:
        if name.split("$")[0] in REQUIRED.get(owner, ()) and "$" in name and "$lambda$" not in name:
            errors.add((owner, name, sig))
        todo, seen, outside = [owner], set(), False
        while todo:
            current = todo.pop()
            if current in seen:
                continue
            seen.add(current)
            if (current, name, sig) in definitions:
                break
            if current not in parents and not current.startswith(PREFIX):
                outside = True
            elif name != "<init>":
                todo.extend(parents.get(current, ()))
        else:
            target = external if outside and "$" not in name and owner not in REQUIRED else errors
            target.add((owner, name, sig))
    for group, entries in [("REVIEW", external), ("ERROR", errors)]:
        for item in sorted(entries):
            print(group, *item)
    print(f"{len(dex)} DEX, {len(references)} app member IDs, {len(errors)} errors, {len(external)} need review")
    return 1 if errors else (2 if external else 0)


if __name__ == "__main__":
    sys.exit(audit(*sys.argv[1:]))
