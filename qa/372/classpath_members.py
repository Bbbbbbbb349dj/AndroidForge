"""Read JVM class declarations on demand for the pre-packaging D8 audit only."""
import io
from pathlib import Path
import zipfile


def declarations(data):
    stream = io.BytesIO(data)

    def number(n=2):
        raw = stream.read(n)
        if len(raw) != n:
            raise EOFError("Truncated class")
        return int.from_bytes(raw, "big")

    if number(4) != 0xcafebabe:
        raise ValueError("Invalid class")
    stream.read(4)
    pool = [None]
    count = number()
    while len(pool) < count:
        tag = number(1)
        if tag == 1:
            pool.append(stream.read(number()).replace(b"\xc0\x80", b"\x00").decode("utf8", "surrogatepass"))
        elif tag == 7:
            pool.append(number())
        else:
            width = {3:4, 4:4, 5:8, 6:8, 8:2, 9:4, 10:4, 11:4, 12:4, 15:3, 16:2, 17:4, 18:4, 19:2, 20:2}[tag]
            stream.read(width)
            pool.extend([None] * (2 if width == 8 else 1))

    def descriptor(index):
        return "L" + pool[pool[index]] + ";"

    number()
    owner = descriptor(number())
    base = number()
    parents = [descriptor(base)] if base else []
    parents.extend(descriptor(number()) for _ in range(number()))
    definitions = set()
    for _ in range(2):
        for _ in range(number()):
            number()
            definitions.add((owner, pool[number()], pool[number()]))
            for _ in range(number()):
                number()
                stream.seek(number(4), 1)
    return parents, definitions


def add_dependencies(list_file, parents, definitions, references):
    archives = {}
    for line in Path(list_file).read_text().splitlines():
        if not line.endswith(".jar"):
            continue
        jar = zipfile.ZipFile(line)
        for name in jar.namelist():
            if name.endswith(".class"):
                archives.setdefault("L" + name[:-6] + ";", jar)
    todo = [owner for owner, name, sig in references if (owner, name, sig) not in definitions]
    seen = set()
    while todo:
        owner = todo.pop()
        if owner in seen:
            continue
        seen.add(owner)
        if owner not in parents and owner in archives:
            hierarchy, members = declarations(archives[owner].read(owner[1:-1] + ".class"))
            definitions.update(members)
            parents[owner] = hierarchy
        todo.extend(parents.get(owner, ()))
    for jar in set(archives.values()):
        jar.close()
