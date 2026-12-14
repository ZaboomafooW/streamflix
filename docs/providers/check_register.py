"""Run from repository root. Check inventory and dispatch coverage, never contact providers."""
import csv
from pathlib import Path
import re

root = Path("app/src/main/java/com/streamflixreborn/streamflix")
with Path(__file__).with_name("register.tsv").open(encoding="utf-8") as source:
    rows = list(csv.DictReader(source, delimiter="\t"))
names = {row["Class"] for row in rows}
assert len(names) == len(rows), "Duplicate integration name"
for row in rows:
    assert None not in row and all(row.values()), row
    path = Path(row["File"])
    assert (path if path.parts[0] == "app" else root / path).is_file(), path
    assert row["Status"] in {"VERIFIED", "NOT VERIFIED", "NEEDS UPDATE",
                             "UNCONFIGURED", "RESTRICTED", "NOT APPLICABLE"}
files = {row["File"] for row in rows}
for directory in ("extractors", "providers"):
    paths = {str(f.relative_to(root)) for f in (root / directory).glob("*.kt")}
    assert not paths - files, paths - files
    print(directory, len(paths))
registry = (root / "providers/Provider.kt").read_text()
providers = re.findall(r'^\s*(\w+Provider)(?:\("[^"]+"\))? to ProviderSupport', registry, re.M)
dispatch = (root / "extractors/Extractor.kt").read_text()
dispatch = dispatch.split("private fun registeredExtractors() = listOf(")[1].split("suspend fun extract")[0]
adapters = re.findall(r"^\s*([\w.]+)\(\),?", dispatch, re.M)
assert providers and adapters
for values in (providers, adapters):
    assert not set(values) - names, set(values) - names
print(len(rows), "rows,", len(set(providers)), "provider classes,", len(providers),
      "catalog registrations,", len(adapters), "dispatch entries")
