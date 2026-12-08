#!/usr/bin/env python3
"""Structural and selected-graph checks, not independent checksum authentication."""
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

COORD = re.compile(r"[^:\s=*,]+:[^:\s=*,]+:[^:\s=*,]+")
SHA256 = re.compile(r"[0-9a-fA-F]{64}")


def locks(path):
    result = {}
    for line in path.read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        key, sep, configs = line.partition("=")
        if not sep or (key != "empty" and not COORD.fullmatch(key)):
            raise ValueError(f"invalid lock record: {path}: {line}")
        names = configs.split(",") if configs else []
        if key != "empty" and not names:
            raise ValueError(f"missing configurations: {line}")
        for name in names:
            if not name:
                raise ValueError("empty configuration")
            result.setdefault(name, set())
            if key != "empty":
                result[name].add(key)
    return result


def verify_metadata(path):
    root = ET.parse(path).getroot()
    for element in root.iter():
        element.tag = element.tag.rsplit("}", 1)[-1]
        if element.tag in {"trusted-artifacts", "trusted-keys", "trust", "ignored-keys"} and len(element):
            raise ValueError("trust bypass is not permitted in candidate")
        if element.tag == "trust" or element.attrib.get("regex") == "true":
            raise ValueError("trust/regex bypass")
    cfg = root.find("configuration")
    if cfg is None or cfg.findtext("verify-metadata") != "true":
        raise ValueError("metadata verification must be enabled")
    components = root.findall("./components/component")
    if not components:
        raise ValueError("no verified components")
    for component in components:
        for key in ("group", "name", "version"):
            if not component.get(key) or "*" in component.get(key, ""):
                raise ValueError("invalid component")
        artifacts = component.findall("artifact")
        if not artifacts:
            raise ValueError("missing artifact")
        for artifact in artifacts:
            checksums = artifact.findall("sha256")
            if len(checksums) != 1 or not SHA256.fullmatch(checksums[0].get("value", "")):
                raise ValueError("missing or ambiguous SHA256")
            if checksums[0].find("also-trust") is not None:
                raise ValueError("alternate checksum trust requires independent review")
    return len(components)


def check(root, graphs):
    count = verify_metadata(root / "gradle/verification-metadata.xml")
    app = locks(root / "app/gradle.lockfile")
    core = locks(root / "core-model/gradle.lockfile")
    buildscript = locks(root / "buildscript-gradle.lockfile")
    if not any(core.values()) or not buildscript.get("classpath"):
        raise ValueError("missing core or buildscript dependencies")
    if not graphs or not isinstance(graphs, dict):
        raise ValueError("empty selected graphs")
    for name, selected in graphs.items():
        if not isinstance(selected, list) or len(selected) != len(set(selected)):
            raise ValueError(f"invalid graph: {name}")
        if name not in app or app[name] != set(selected):
            raise ValueError(f"selected graph and lock differ: {name}; "
                             f"missing={set(selected)-app.get(name,set())}; extra={app.get(name,set())-set(selected)}")
    print(f"PASS: {count} checksum-bearing components, {len(graphs)} exact app/UTP graph locks, core and buildscript locks")


if __name__ == "__main__":
    check(Path(sys.argv[1]), json.loads(Path(sys.argv[2]).read_text()))
