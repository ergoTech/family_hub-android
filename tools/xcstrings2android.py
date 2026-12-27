#!/usr/bin/env python3
"""Generate Android string resources from the iPhone app's String Catalogs.

Usage: tools/xcstrings2android.py <family-hub checkout> [--demo] [--out app/src/main/res]

`--demo` writes only the demo's two tables: `Demo` to `values*/demo.xml`, and `DemoContent` (the sample family's words,
looked up by their English text) to `raw*/demo_content.json`. The demo's Android wording is in `tools/android-wording-demo.json`; a key
`DemoContent:<English text>` there replaces a content word, in every language including `en`. A plain run leaves
both tables out.

The checkout must sit on a release tag with clean catalogues; the tag goes into
the header of every generated file. All `ios/FamilyHub/Resources/*.xcstrings`
tables except the demo's two and those of `SKIPPED_TABLES` merge into one `values*/strings.xml` per
language of `FOLDERS`; a catalogue language that is not in `FOLDERS` is skipped
without a check. Anything that cannot be carried over exactly (an unknown variation or
format specifier, a key that means different things in two tables, a missing
translation) stops the run instead of being guessed. Standard library only.

Android wording: `tools/android-wording.json` replaces the text of a string that
names an iOS thing (iPhone, Face ID, Safari, the App Store...) with the Android
app's own, under the same resource name, in every language:

    {"<resource name>": {"comment": "<translator note for Android>",
                         "upstream": {"<language>": "<catalogue text>", ...},
                         "android": {"<language>": "<Android text>", ...}}}

Texts are in the catalogue's format (`%@`, `%lld`, `%1$@`). `upstream` is the
catalogue text the Android text was written for: when a family-hub release
changes it in any language, the run stops until the override is reviewed. The
run also stops when an override names a key the catalogues do not have, misses
or adds a language, changes a text's placeholders, or changes nothing.
"""

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

RESOURCES = "ios/FamilyHub/Resources"
DEMO_TABLE = "Demo"
DEMO_CONTENT = "DemoContent"
# `Export` and `Credentials` are the iPhone's own system features (Credential Exchange, the password AutoFill extension):
# this app has neither.
SKIPPED_TABLES = {"Watch", "InfoPlist", "Export", "Credentials", DEMO_TABLE, DEMO_CONTENT}
SOURCE = "en"
# Catalogue language -> Android resource folder.
FOLDERS = {
    "en": "values",
    "uk": "values-uk",
    "de": "values-de",
    "pl": "values-pl",
    "es": "values-es",
    "fr": "values-fr",
    "it": "values-it",
    "pt-BR": "values-pt-rBR",
    "nl": "values-nl",
    "tr": "values-tr",
    "ar": "values-ar",
    "zh-Hans": "values-b+zh+Hans",
    "zh-Hant": "values-b+zh+Hant",
}
QUANTITIES = ["zero", "one", "two", "few", "many", "other"]
CONTENT_PREFIX = "DemoContent:"
CONVERSIONS = {"@": "s", "lld": "d"}
SPECIFIER = re.compile(r"%(\d+\$)?(@|lld)")
WORDING = Path(__file__).resolve().parent / "android-wording.json"
DEMO_WORDING = Path(__file__).resolve().parent / "android-wording-demo.json"


class Unsupported(Exception):
    pass


def resource_name(key):
    name = key.replace(".", "_").replace("-", "_")
    if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", name):
        raise Unsupported(f"{key}: not a resource name")
    return name


def android_value(text, where):
    """Converts format specifiers and escapes a text for a string resource."""
    specifiers = SPECIFIER.findall(text)
    if "%" in SPECIFIER.sub("", text):
        raise Unsupported(f"{where}: unsupported format specifier or literal '%': {text!r}")
    if len(specifiers) > 1 and not all(position for position, _ in specifiers):
        raise Unsupported(f"{where}: several arguments need explicit positions: {text!r}")
    text = SPECIFIER.sub(lambda m: "%" + (m[1] or "") + CONVERSIONS[m[2]], text)

    out = []
    for i, char in enumerate(text):
        if char in "\\'\"":
            out.append("\\" + char)
        elif char == "\n":
            out.append("\\n")
        elif char == "\t":
            out.append("\\t")
        elif char == "&":
            out.append("&amp;")
        elif char == "<":
            out.append("&lt;")
        elif char == ">":
            out.append("&gt;")
        elif i == 0 and char in "@?":
            out.append("\\" + char)
        elif char == " " and (i == 0 or i == len(text) - 1 or text[i - 1] == " "):
            # aapt2 trims and collapses plain spaces.
            out.append("\\u0020")
        elif char != " " and (char.isspace() or not char.isprintable()):
            # No-break spaces, bidi marks and the like stay visible in the file.
            if ord(char) > 0xFFFF:
                raise Unsupported(f"{where}: cannot escape U+{ord(char):X}")
            out.append(f"\\u{ord(char):04x}")
        else:
            out.append(char)
    return "".join(out)


def localization(entry, key, language):
    """One language of an entry: a string, or a {quantity: string} dict."""
    node = entry.get("localizations", {}).get(language)
    where = f"{key} [{language}]"
    if node is None:
        raise Unsupported(f"{where}: missing")

    def value(holder):
        if set(holder) != {"stringUnit"} or not holder["stringUnit"].get("value"):
            raise Unsupported(f"{where}: unsupported or empty string unit")
        # The source language keeps the state "new"; a translation must be finished.
        if language != SOURCE and holder["stringUnit"].get("state") != "translated":
            raise Unsupported(f"{where}: not translated")
        return holder["stringUnit"]["value"]

    if set(node) == {"stringUnit"}:
        return value(node)
    if set(node) == {"variations"} and set(node["variations"]) == {"plural"}:
        forms = node["variations"]["plural"]
        if not set(forms) <= set(QUANTITIES) or "other" not in forms:
            raise Unsupported(f"{where}: unsupported plural categories {sorted(forms)}")
        return {quantity: value(forms[quantity]) for quantity in QUANTITIES if quantity in forms}
    raise Unsupported(f"{where}: unsupported localization {sorted(node)}")


def load(resources, only=None):
    """Returns {resource name: (comments, {language: string or plural dict})}; of the table [only], when given."""
    wanted = (lambda stem: stem == only) if only else (lambda stem: stem not in SKIPPED_TABLES)
    tables = sorted(p for p in resources.glob("*.xcstrings") if wanted(p.stem))
    if not tables:
        raise Unsupported(f"no catalogues in {resources}")
    entries = {}
    keys = {}
    for table in tables:
        for key, entry in json.loads(table.read_text(encoding="utf-8"))["strings"].items():
            if entry.get("shouldTranslate") is False or entry.get("extractionState") == "stale":
                raise Unsupported(f"{table.name}: {key}: untranslatable or stale entry")
            name = resource_name(key)
            if keys.setdefault(name, key) != key:
                raise Unsupported(f"{key} and {keys[name]} both become {name}")
            values = {language: localization(entry, key, language) for language in FOLDERS}
            comments, known = entries.setdefault(name, ([], values))
            if known != values:
                raise Unsupported(f"{key}: the tables disagree about its text")
            comment = entry.get("comment", "").strip()
            if comment and comment not in comments:
                comments.append(comment)
    return entries


def unique_keys(pairs):
    """A JSON object of the wording file; a key given twice would silently lose one of its texts."""
    result = {}
    for key, value in pairs:
        if key in result:
            raise Unsupported(f"android wording: {key} is given twice")
        result[key] = value
    return result


def apply_wording(entries, wording):
    """Replaces the text and translator note of the keys named in the Android wording file."""
    for name, override in sorted(wording.items()):
        if name not in entries:
            raise Unsupported(f"android wording: {name}: no such key in the catalogues")
        if set(override) != {"comment", "upstream", "android"}:
            raise Unsupported(f"android wording: {name}: needs exactly comment, upstream and android")
        comment = override["comment"]
        if not isinstance(comment, str) or not comment.strip():
            raise Unsupported(f"android wording: {name}: empty comment")
        _, values = entries[name]
        for part in ("upstream", "android"):
            languages = set(override[part])
            if languages != set(FOLDERS):
                missing = sorted(set(FOLDERS) - languages)
                unknown = sorted(languages - set(FOLDERS))
                raise Unsupported(f"android wording: {name}: {part} misses {missing}, has unknown {unknown}")
        for language in FOLDERS:
            where = f"android wording: {name} [{language}]"
            upstream, android = override["upstream"][language], override["android"][language]
            if not isinstance(values[language], str):
                raise Unsupported(f"{where}: plurals cannot be overridden")
            if upstream != values[language]:
                raise Unsupported(
                    f"{where}: the catalogue text changed to {values[language]!r}; review the override"
                )
            if not isinstance(android, str) or not android.strip():
                raise Unsupported(f"{where}: empty Android text")
            if sorted(SPECIFIER.findall(android)) != sorted(SPECIFIER.findall(upstream)):
                raise Unsupported(f"{where}: placeholders differ from the catalogue's: {android!r}")
        if override["android"] == override["upstream"]:
            raise Unsupported(f"android wording: {name}: changes nothing")
        entries[name] = ([comment.strip()], dict(override["android"]))
    return entries


def xml_comment(text):
    # "--" may not occur inside an XML comment.
    return re.sub(r"-(?=-)", "- ", " ".join(text.split()))


def load_content(resources):
    """The demo's words: {language: {English text: shown text}}; English lists only those that differ from the key."""
    path = resources / f"{DEMO_CONTENT}.xcstrings"
    if not path.is_file():
        raise Unsupported(f"no {path.name} in {resources}")
    content = {language: {} for language in FOLDERS}
    for key, entry in json.loads(path.read_text(encoding="utf-8"))["strings"].items():
        if entry.get("extractionState") == "stale":
            raise Unsupported(f"{path.name}: {key}: stale entry")
        for language in FOLDERS:
            if entry.get("shouldTranslate") is False:
                continue
            if language == SOURCE and language not in entry.get("localizations", {}):
                continue
            text = localization(entry, key, language)
            if not isinstance(text, str):
                raise Unsupported(f"{path.name}: {key} [{language}]: plurals are not supported")
            if sorted(SPECIFIER.findall(text)) != sorted(SPECIFIER.findall(key)):
                raise Unsupported(f"{path.name}: {key} [{language}]: placeholders differ: {text!r}")
            if language != SOURCE or text != key:
                content[language][key] = text
    return content


def apply_content_wording(content, wording):
    """Android wording for the demo's content words, checked as [apply_wording] checks the strings."""
    entries = {
        key: ([], {language: content[language].get(key, key) for language in FOLDERS})
        for key in (name.removeprefix(CONTENT_PREFIX) for name in wording)
        if any(key in words for words in content.values())
    }
    apply_wording(entries, {name.removeprefix(CONTENT_PREFIX): value for name, value in wording.items()})
    for key, (_, values) in entries.items():
        for language in FOLDERS:
            content[language][key] = values[language]
    return content


def raw_folder(folder):
    return "raw" + folder.removeprefix("values")


def render(entries, language, tag, wording_file="tools/android-wording.json"):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f"<!-- Generated by tools/xcstrings2android.py from devXpro/family-hub {tag} and {wording_file}."
        " Do not edit. -->",
        "<!-- The notes are the iPhone app's, except for the keys with Android wording. In the others «this iPhone» is"
        " this device, «Face ID» the system's prompt (fingerprint, face or screen lock; for confirmation keys fingerprint"
        " or face only), «Safari» the browser, and a sign-in key is kept on this device only: Android does not sync it."
        " -->",
        "<resources>",
    ]
    for name in sorted(entries):
        comments, values = entries[name]
        value = values[language]
        where = f"{name} [{language}]"
        for comment in comments:
            lines.append(f"    <!-- {xml_comment(comment)} -->")
        if isinstance(value, str):
            lines.append(f'    <string name="{name}">{android_value(value, where)}</string>')
        else:
            lines.append(f'    <plurals name="{name}">')
            for quantity, text in value.items():
                lines.append(f'        <item quantity="{quantity}">{android_value(text, where)}</item>')
            lines.append("    </plurals>")
    lines.append("</resources>")
    return "\n".join(lines) + "\n"


def git(checkout, *args):
    return subprocess.run(
        ["git", "-C", str(checkout), *args], check=True, capture_output=True, text=True
    ).stdout.strip()


def reference_tag(checkout):
    if git(checkout, "status", "--porcelain", "--", RESOURCES):
        raise Unsupported(f"uncommitted changes in {checkout / RESOURCES}")
    return git(checkout, "describe", "--tags", "--exact-match", "HEAD")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("checkout", type=Path, help="family-hub checkout on a release tag")
    default_out = Path(__file__).resolve().parent.parent / "app/src/main/res"
    parser.add_argument("--out", type=Path, default=default_out, help="Android res folder")
    parser.add_argument("--demo", action="store_true", help="only the demo's tables")
    args = parser.parse_args()

    try:
        tag = reference_tag(args.checkout)
        resources = args.checkout / RESOURCES
        wording_path = DEMO_WORDING if args.demo else WORDING
        wording = json.loads(wording_path.read_text(encoding="utf-8"), object_pairs_hook=unique_keys)
        content_wording = {name: wording.pop(name) for name in list(wording) if name.startswith(CONTENT_PREFIX)}
        if content_wording and not args.demo:
            raise Unsupported("android wording: content words belong to the demo's file")
        entries = apply_wording(load(resources, DEMO_TABLE if args.demo else None), wording)
        # Render everything first: a failure leaves the output untouched.
        name = "demo.xml" if args.demo else "strings.xml"
        files = {
            f"{folder}/{name}": render(entries, language, tag, f"tools/{wording_path.name}")
            for language, folder in FOLDERS.items()
        }
        if args.demo:
            content = apply_content_wording(load_content(resources), content_wording)
            for language, folder in FOLDERS.items():
                files[f"{raw_folder(folder)}/demo_content.json"] = (
                    json.dumps(content[language], ensure_ascii=False, indent=1, sort_keys=True) + "\n"
                )
    except Unsupported as error:
        sys.exit(f"error: {error}")
    except subprocess.CalledProcessError as error:
        sys.exit(f"error: {error.stderr.strip()}")

    for relative, text in files.items():
        path = args.out / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text.encode("utf-8"))
    plurals = sum(isinstance(values[SOURCE], dict) for _, values in entries.values())
    print(f"{tag}: {len(entries)} keys ({plurals} plurals) in {len(FOLDERS)} languages, {len(wording)} with Android wording")


if __name__ == "__main__":
    main()
