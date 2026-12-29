"""Fail closed on release debuggability, backup or extra exported components."""
import re
import sys
from pathlib import Path

def validate(text):
    # aapt xmltree indentation marks hierarchy; retain component-local attributes.
    stack = []
    app = None
    components = []
    for line in text.splitlines():
        element = re.match(r"^(\s*)E: ([\w-]+)\b",line)
        if element:
            indent, tag = len(element.group(1)), element.group(2)
            while stack and stack[-1][0] >= indent:
                stack.pop()
            attrs = {}
            if tag == "application":
                if app is not None:
                    raise ValueError("Duplicate application")
                app = attrs
            if tag in ("activity","activity-alias","service","receiver","provider"):
                components.append((tag,attrs))
            stack.append((indent,tag,attrs))
        elif stack:
            a = re.match(r"^\s*A: android:([\w]+)(?:\([^)]*\))?=(.*)$",line)
            if a:
                stack[-1][2][a.group(1)]=a.group(2)
    if app is None:
        raise ValueError("Missing application")
    def boolean(attrs,key):
        raw=attrs.get(key)
        if raw is None:
            return None
        if raw in ("(type 0x12)0x0","(type 0x12)0x00000000"):
            return False
        if raw in ("(type 0x12)0xffffffff","(type 0x12)0x1","(type 0x12)0x00000001"):
            return True
        raise ValueError("Unrecognized boolean: "+raw)
    if boolean(app,"debuggable") is True or boolean(app,"testOnly") is True:
        raise ValueError("Debug/test-only release")
    if boolean(app,"allowBackup") is not False:
        raise ValueError("Release backup not explicitly disabled")
    for key in ("dataExtractionRules","fullBackupContent"):
        if not app.get(key,"").startswith("@0x"):
            raise ValueError("Missing packaged backup resource: "+key)
    exported=[]
    for tag,attrs in components:
        name=attrs.get("name","").split('"')[1] if '"' in attrs.get("name","") else ""
        if tag == "receiver" and name == "androidx.profileinstaller.ProfileInstallReceiver":
            raise ValueError("Unexpected release tooling receiver: "+name)
        state=boolean(attrs,"exported")
        if state is None:
            raise ValueError("Component has no explicit exported policy: "+name)
        if state:
            exported.append((tag,name))
    if exported != [("activity","com.androidmocks.app.MainActivity")]:
        raise ValueError("Unexpected exported components: "+repr(exported))
    return True

if __name__ == "__main__":
    validate(Path(sys.argv[1]).read_text())
    print("PASS: release manifest policy")
