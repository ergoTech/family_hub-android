#!/usr/bin/env python3
"""Tests of tools/xcstrings2android.py: the Android wording step and the checked-in wording file.

Run: python3 tools/test_xcstrings2android.py (standard library only; CI runs it).
"""

import importlib.util
import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("xcstrings2android", HERE / "xcstrings2android.py")
generator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(generator)

LANGUAGES = list(generator.FOLDERS)


def everywhere(text):
    return {language: f"{text} ({language})" for language in LANGUAGES}


def catalogue():
    """Entries as `load` returns them: {resource name: (comments, {language: text})}."""
    return {
        "open_safari": (["Button: opens Safari."], everywhere("Open in Safari")),
        "remove_hub": (["Dialog title."], everywhere("Remove %@ from this iPhone?")),
        "days": (["Counter."], {language: {"one": "%lld day", "other": "%lld days"} for language in LANGUAGES}),
    }


def override(name="open_safari", **changes):
    entries = catalogue()
    upstream = dict(entries[name][1])
    android = {language: text.replace("Safari", "browser").replace("iPhone", "device") for language, text in upstream.items()}
    result = {"comment": "Button: opens the default browser.", "upstream": upstream, "android": android}
    result.update(changes)
    return {name: result}


class ApplyWordingTest(unittest.TestCase):
    def fails(self, wording, message, entries=None):
        with self.assertRaises(generator.Unsupported) as raised:
            generator.apply_wording(entries or catalogue(), wording)
        self.assertIn(message, str(raised.exception))

    def test_replaces_text_and_note_under_the_same_name(self):
        entries = generator.apply_wording(catalogue(), override())
        comments, values = entries["open_safari"]
        self.assertEqual(["Button: opens the default browser."], comments)
        self.assertEqual("Open in browser (uk)", values["uk"])
        self.assertEqual(catalogue()["remove_hub"], entries["remove_hub"])

    def test_some_languages_only(self):
        wording = override()
        wording["open_safari"]["android"] = dict(wording["open_safari"]["upstream"], fr="Ouvrir dans le navigateur")
        values = generator.apply_wording(catalogue(), wording)["open_safari"][1]
        self.assertEqual("Ouvrir dans le navigateur", values["fr"])
        self.assertEqual("Open in Safari (en)", values["en"])

    def test_unknown_key(self):
        wording = {"open_chrome": override()["open_safari"]}
        self.fails(wording, "open_chrome: no such key in the catalogues")

    def test_missing_language(self):
        wording = override()
        del wording["open_safari"]["android"]["pt-BR"]
        self.fails(wording, "android misses ['pt-BR']")

    def test_missing_upstream_language(self):
        wording = override()
        del wording["open_safari"]["upstream"]["zh-Hant"]
        self.fails(wording, "upstream misses ['zh-Hant']")

    def test_unknown_language(self):
        wording = override()
        wording["open_safari"]["android"]["pt"] = "Abrir no navegador"
        self.fails(wording, "has unknown ['pt']")

    def test_upstream_english_changed(self):
        entries = catalogue()
        entries["open_safari"][1]["en"] = "Open in Safari now"
        self.fails(override(), "open_safari [en]: the catalogue text changed", entries)

    def test_upstream_translation_changed(self):
        entries = catalogue()
        entries["open_safari"][1]["pl"] = "Otwórz w Safari"
        self.fails(override(), "open_safari [pl]: the catalogue text changed", entries)

    def test_placeholder_dropped(self):
        wording = override("remove_hub")
        wording["remove_hub"]["android"]["de"] = "Hub von diesem Gerät entfernen?"
        self.fails(wording, "remove_hub [de]: placeholders differ")

    def test_placeholder_changed_type(self):
        wording = override("remove_hub")
        wording["remove_hub"]["android"]["uk"] = "Вилучити %lld з цього пристрою?"
        self.fails(wording, "remove_hub [uk]: placeholders differ")

    def test_placeholder_added(self):
        wording = override("remove_hub")
        wording["remove_hub"]["android"]["en"] = "Remove %@ from %@?"
        self.fails(wording, "remove_hub [en]: placeholders differ")

    def test_changes_nothing(self):
        wording = override()
        wording["open_safari"]["android"] = dict(wording["open_safari"]["upstream"])
        self.fails(wording, "open_safari: changes nothing")

    def test_empty_comment(self):
        self.fails(override(comment=" "), "open_safari: empty comment")

    def test_empty_text(self):
        wording = override()
        wording["open_safari"]["android"]["ar"] = ""
        self.fails(wording, "open_safari [ar]: empty Android text")

    def test_unknown_field(self):
        wording = override()
        wording["open_safari"]["source"] = {}
        self.fails(wording, "needs exactly comment, upstream and android")

    def test_plural(self):
        wording = {"days": {"comment": "Counter.", "upstream": everywhere("x"), "android": everywhere("y")}}
        self.fails(wording, "days [en]: plurals cannot be overridden")


class UniqueKeysTest(unittest.TestCase):
    def test_a_key_given_twice(self):
        text = '{"open_safari": {}, "open_safari": {}}'
        with self.assertRaises(generator.Unsupported) as raised:
            json.loads(text, object_pairs_hook=generator.unique_keys)
        self.assertIn("open_safari is given twice", str(raised.exception))


class WordingFileTest(unittest.TestCase):
    """The checked-in file itself: well formed, every text renders as a string resource."""

    def test_the_wording_file(self):
        wording = json.loads(generator.WORDING.read_text(encoding="utf-8"), object_pairs_hook=generator.unique_keys)
        self.assertTrue(wording)
        for name, entry in wording.items():
            self.assertEqual({"comment", "upstream", "android"}, set(entry), name)
            for part in ("upstream", "android"):
                self.assertEqual(LANGUAGES, list(entry[part]), f"{name}: {part} in the generator's language order")
            for language, text in entry["android"].items():
                generator.android_value(text, f"{name} [{language}]")
                self.assertNotIn("\\u", text, f"{name} [{language}]: a typed escape, not the character")


class LoadTest(unittest.TestCase):
    """`load` reads the languages of FOLDERS and skips every other language of a catalogue, unchecked."""

    def write_catalogue(self, directory, extra):
        localizations = {
            language: {"stringUnit": {"state": "translated", "value": f"Hello ({language})"}} for language in LANGUAGES
        }
        localizations["en"]["stringUnit"]["state"] = "new"
        localizations.update(extra)
        catalogue = {"strings": {"hello": {"localizations": localizations}}, "version": "1.0"}
        (directory / "Localizable.xcstrings").write_text(json.dumps(catalogue), encoding="utf-8")

    def test_a_language_outside_folders_is_skipped(self):
        # Untranslated, plural-less and missing in the other languages: any check of it would stop the run.
        extra = {"xx": {"stringUnit": {"state": "new", "value": ""}}, "yy": {"variations": {"device": {}}}}
        with tempfile.TemporaryDirectory() as tmp:
            self.write_catalogue(Path(tmp), extra)
            entries = generator.load(Path(tmp))
        _, values = entries["hello"]
        self.assertEqual(LANGUAGES, list(values))
        self.assertNotIn("xx", values)
        self.assertNotIn("yy", values)

    def test_a_language_of_folders_is_still_required(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.write_catalogue(Path(tmp), {})
            catalogue = json.loads((Path(tmp) / "Localizable.xcstrings").read_text(encoding="utf-8"))
            del catalogue["strings"]["hello"]["localizations"]["de"]
            (Path(tmp) / "Localizable.xcstrings").write_text(json.dumps(catalogue), encoding="utf-8")
            with self.assertRaises(generator.Unsupported) as raised:
                generator.load(Path(tmp))
        self.assertIn("hello [de]: missing", str(raised.exception))


class ResourceFoldersTest(unittest.TestCase):
    """The app has the languages of FOLDERS and no others: a `values*` folder with strings is one of them."""

    def test_every_folder_with_strings_is_a_generated_one(self):
        res = HERE.parent / "app/src/main/res"
        found = set()
        for folder in res.glob("values*"):
            for file in folder.glob("*.xml"):
                root = ET.parse(file).getroot()
                if any(element.tag in ("string", "plurals") for element in root):
                    found.add(folder.name)
        self.assertEqual(set(generator.FOLDERS.values()), found)


if __name__ == "__main__":
    unittest.main()
