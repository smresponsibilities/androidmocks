"""Advisory inventory for public Maven coordinates, not exploitability clearance."""
import argparse
import json
from pathlib import Path
import urllib.request
import xml.etree.ElementTree as ET

NS = {"v": "https://schema.gradle.org/dependency-verification"}
URL = "https://api.osv.dev/v1/querybatch"


def inventory(root):
    packages = {}
    for path in sorted(root.rglob("gradle.lockfile")):
        for line in path.read_text().splitlines():
            if not line or line.startswith("#") or line.startswith("empty="):
                continue
            coordinate, configs = line.split("=", 1)
            group, name, version = coordinate.split(":")
            entry = packages.setdefault((group, name, version), set())
            entry.update(f"{path.relative_to(root)}:{config}" for config in configs.split(","))
    xml = ET.parse(root / "gradle/verification-metadata.xml")
    for node in xml.findall(".//v:component", NS):
        key = tuple(node.attrib[k] for k in ("group", "name", "version"))
        packages.setdefault(key, set()).add("verification-metadata")
    if not packages:
        raise ValueError("empty dependency inventory")
    return packages


def post(queries):
    request = urllib.request.Request(URL, data=json.dumps({"queries": queries}).encode(),
                                     headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(request, timeout=45) as response:
        return json.load(response)["results"]


def scan(packages, query=post):
    result = []
    keys = sorted(packages)
    for start in range(0, len(keys), 50):
        batch = keys[start:start+50]
        queries = [{"package": {"ecosystem": "Maven", "name": f"{g}:{n}"}, "version": v}
                   for g, n, v in batch]
        responses = query(queries)
        if len(responses) != len(batch):
            raise ValueError("OSV response count mismatch")
        for key, request, response in zip(batch, queries, responses):
            if "error" in response:
                raise ValueError("OSV returned an error")
            ids = {v["id"] for v in response.get("vulns", [])}
            tokens = set()
            while token := response.get("next_page_token"):
                if token in tokens:
                    raise ValueError("OSV repeated a pagination token")
                tokens.add(token)
                page = query([{**request, "page_token": token}])
                if len(page) != 1 or "error" in page[0]:
                    raise ValueError("invalid OSV page")
                response = page[0]
                ids.update(v["id"] for v in response.get("vulns", []))
            result.append({"coordinate": ":".join(key), "evidence": sorted(packages[key]),
                           "advisory_ids": sorted(ids)})
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    rows = scan(inventory(args.root))
    with args.output.open("x") as out:
        json.dump({"source": URL, "components": rows}, out, indent=2)
        out.write("\n")
    findings = [r for r in rows if r["advisory_ids"]]
    print(f"Queried {len(rows)} coordinates; {len(findings)} with advisory matches.")
    for row in findings:
        print(row["coordinate"], ", ".join(row["advisory_ids"]))
    print("Inventory only: no reachability, packaging, or provenance clearance.")


if __name__ == "__main__":
    main()
