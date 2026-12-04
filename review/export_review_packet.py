#!/usr/bin/env python3
"""Export exact Git UTF-8 blobs at pinned refs; no working-tree source substitutions."""
import hashlib
import pathlib
import subprocess
import sys

REFS = {
    "renderer": "d4302f564c2a0cc63c6499b9dce663941de18462",
    "research": "2315c2ff93784e32609909d55a6ec86b9c903bd2",
    "video": "ad4b708ec35dec57416b861ef4050994e1963722",
    "security": "d8a09d9fe26d7c410240378dc2bdee963d316015",
}
OUT = pathlib.Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
prompt = pathlib.Path("review/REVIEW_INSTRUCTIONS.txt").read_bytes()
(OUT / "REVIEW_INSTRUCTIONS.txt").write_bytes(prompt)

def git(*args):
    return subprocess.check_output(["git", *args])

def tree(ref):
    if git("rev-parse", ref + "^{commit}").decode().strip() != ref:
        raise RuntimeError("Incorrect source commit " + ref)
    result = {}
    for row in git("ls-tree", "-r", "-z", "-l", ref).split(b"\0"):
        if not row:
            continue
        meta, name = row.split(b"\t", 1)
        mode, kind, sha, size = meta.split()
        if kind == b"blob":
            result[name.decode("utf-8")] = (sha.decode(), int(size))
    return result

trees = {group: tree(ref) for group, ref in REFS.items()}
index = ["group\tcommit\tpath\tgit_blob_sha1\tbytes\tstatus"]
packets = {}
count = 0
excluded = 0
for group, ref in REFS.items():
    chunks = [
        ("ANDROIDMOCKS SOURCE SNAPSHOT — " + group.upper() + "\nCommit: " + ref + "\n"
         + ("Complete tracked UTF-8 text snapshot." if group == "renderer" else
            "Only new or differing blobs versus renderer snapshot; identical files are represented there.")
         + "\nComplete source bytes between markers. No added line numbers.\n").encode("utf-8")
    ]
    for path, (sha, size) in trees[group].items():
        if group != "renderer" and trees["renderer"].get(path) == (sha, size):
            continue
        blob = git("cat-file", "blob", sha)
        if len(blob) != size or hashlib.sha1(b"blob " + str(size).encode() + b"\0" + blob).hexdigest() != sha:
            raise RuntimeError("Git blob mismatch: " + path)
        try:
            blob.decode("utf-8")
            binary = b"\0" in blob
        except UnicodeDecodeError:
            binary = True
        if binary or pathlib.Path(path).suffix.lower() in (".jar", ".png", ".jpg", ".zip", ".so", ".glb", ".apk"):
            excluded += 1
            status = "excluded-binary"
        else:
            status = "verified-full-text"
            count += 1
            chunks.append(("\n======== BEGIN FILE: " + path + " ========\nCommit: " + ref +
                "\nGit blob SHA-1: " + sha + "\nUTF-8 bytes: " + str(size) +
                "\n-------- SOURCE START --------\n").encode("utf-8"))
            chunks.append(blob)
            if not blob.endswith(b"\n"):
                chunks.append(b"\n")
            chunks.append(("-------- SOURCE END --------\n======== END FILE: " + path + " ========\n").encode("utf-8"))
        index.append("\t".join([group, ref, path, sha, str(size), status]))
    packet = b"".join(chunks)
    packets[group] = packet
    (OUT / ("SOURCE_" + group.upper() + ".txt")).write_bytes(packet)
idx = ("\n".join(index) + "\n").encode("utf-8")
(OUT / "SOURCE_INDEX.tsv").write_bytes(idx)
summary = (f"\nSOURCE INVENTORY: {count} complete UTF-8 files; {excluded} binary entries excluded. "
           "Every source blob SHA-1 and byte size verified. Distinct snapshots are not a merged tree. "
           "See manifest for omitted binaries. Source delimiters are not source.\n\n").encode("utf-8")
full = prompt + summary + idx + b"\n" + b"\n\n".join(packets.values())
(OUT / "ANDROIDMOCKS_FULL_AUDIT.txt").write_bytes(full)
if count != 100 or excluded != 2:
    raise RuntimeError(f"Unexpected inventory: {count=} {excluded=}")
if full.count(b"======== BEGIN FILE: ") != count:
    raise RuntimeError("Marker count mismatch")
checks = []
for p in sorted(OUT.iterdir()):
    if p.is_file() and p.name != "SHA256SUMS":
        checks.append(hashlib.sha256(p.read_bytes()).hexdigest() + "  " + p.name)
(OUT / "SHA256SUMS").write_text("\n".join(checks) + "\n")
print(f"Verified {count} full-text files, {excluded} binary exclusions; combined packet {len(full)} bytes.")
print("\n".join(checks))
