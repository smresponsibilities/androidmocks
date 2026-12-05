"""Negative test only: change exactly the candidate Filament AAR checksum."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

path=Path(sys.argv[1])
ns={"v":"https://schema.gradle.org/dependency-verification"}
tree=ET.parse(path)
nodes=tree.findall(".//v:component[@group='com.google.android.filament'][@name='filament-android'][@version='1.81.1']/v:artifact[@name='filament-android-1.81.1.aar']/v:sha256",ns)
if len(nodes)!=1:
    raise ValueError("Expected exactly one reviewed negative-control target")
old=nodes[0].attrib["value"]
if len(old)!=64 or old=="0"*64:
    raise ValueError("Unexpected original digest")
nodes[0].set("value","0"*64)
ET.register_namespace("",ns["v"])
tree.write(path,encoding="utf-8",xml_declaration=True)
