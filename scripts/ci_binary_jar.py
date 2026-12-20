"""Select the single binary produced by an ARC subproject for verification and upload."""
import sys
from pathlib import Path

module, artifact = sys.argv[1:]
binaries = [
    jar for jar in (Path(module) / "build/libs").glob(f"{artifact}-*.jar")
    if jar.is_file() and not jar.name.endswith(("-plain.jar", "-sources.jar", "-javadoc.jar"))
]
if len(binaries) != 1:
    raise SystemExit(f"Expected one {artifact} binary in {module}/build/libs, got {binaries}")
print(binaries[0])
