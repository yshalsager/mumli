"""Resource-level guards; real TalkBack and layout behavior still need a device."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
A = "{http://schemas.android.com/apk/res/android}"


def layout(name):
    return ET.parse(RES / "layout" / f"{name}.xml").getroot()


def by_id(root, name):
    return next(node for node in root.iter() if node.get(A + "id") == "@+id/" + name)


def luminance(color):
    channels = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    return sum(weight * (value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4)
               for weight, value in zip((0.2126, 0.7152, 0.0722), channels))


def contrast(first, second):
    low, high = sorted((luminance(first), luminance(second)))
    return (high + 0.05) / (low + 0.05)


class AccessibilityTest(unittest.TestCase):
    def test_commands_are_not_selection_toggles(self):
        root = layout("part_controls")
        self.assertFalse(any("ToggleGroup" in node.tag for node in root.iter()))

    def test_progress_has_one_accessible_value_and_a_stable_live_status(self):
        root = layout("part_controls")
        self.assertEqual(by_id(root, "status").get(A + "accessibilityLiveRegion"), "polite")
        self.assertTrue(by_id(root, "prog").get(A + "contentDescription"))
        self.assertEqual(by_id(root, "filePercent").get(A + "importantForAccessibility"), "no")
        self.assertEqual(by_id(layout("voice_input"), "imePreview").get(A + "accessibilityLiveRegion"), "none")

    def test_buttons_wrap_and_icon_actions_have_names(self):
        for name in ("part_controls", "part_result", "voice_input"):
            for node in layout(name).iter("com.google.android.material.button.MaterialButton"):
                with self.subTest(layout=name, button=node.get(A + "id")):
                    if node.get(A + "text"):
                        self.assertEqual(node.get(A + "singleLine"), "false")
                        self.assertGreaterEqual(float(node.get(A + "minHeight").removesuffix("dp")), 48)
                    else:
                        self.assertTrue(node.get(A + "contentDescription"))
                        for dimension in ("layout_width", "layout_height"):
                            self.assertGreaterEqual(float(node.get(A + dimension).removesuffix("dp")), 48)

    def test_voice_keyboard_reserves_space_for_system_controls(self):
        root = layout("voice_input")
        self.assertGreaterEqual(float(root.get(A + "paddingBottom").removesuffix("dp")), 48)

    def test_voice_editing_and_recovery_controls(self):
        root = layout("voice_input")
        for name in ("imeKeyboard", "imeBackspace", "imeMore"):
            self.assertTrue(by_id(root, name).get(A + "contentDescription"))
        for name in ("imeCopy", "imeSetup"):
            self.assertEqual(by_id(root, name).get(A + "visibility"), "gone")
        self.assertTrue(by_id(root, "imeSpace").get(A + "text"))
        self.assertTrue(by_id(root, "imeEnter").get(A + "text"))
        menu = ET.parse(RES / "menu/voice_input.xml").getroot()
        self.assertEqual(menu.find("item").get(A + "title"), "@string/voice_setup")

    def test_accessibility_strings_are_translated(self):
        english = {node.get("name"): node.text for node in ET.parse(RES / "values/strings.xml").findall("string")}
        arabic = {node.get("name"): node.text for node in ET.parse(RES / "values-ar/strings.xml").findall("string")}
        self.assertEqual(english.keys(), arabic.keys())
        for name in ("processing_progress", "section_transcript", "record_audio", "voice_start_description",
                     "voice_stop_description", "start_live_description", "stop_live_description"):
            self.assertTrue(english[name] and arabic[name])
        for strings in (english, arabic):
            self.assertEqual(strings["file_progress"], "%1$d%%")
            for visible, spoken in (("record", "record_audio"), ("stop_recording", "stop_recording_description"),
                                    ("live", "start_live_description"), ("stop_live", "stop_live_description"),
                                    ("voice_start", "voice_start_description"), ("voice_stop", "voice_stop_description"),
                                    ("voice_keyboard", "voice_keyboard_description")):
                self.assertIn(strings[visible].casefold(), strings[spoken].casefold(), "spoken name must retain the visible label")

    def test_baseline_text_contrast_in_both_themes(self):
        for variant in ("values", "values-night"):
            style = ET.parse(RES / variant / "themes.xml").find("style[@name='AppTheme']")
            colors = {node.get("name"): node.text for node in style}
            pairs = [(foreground, background)
                     for foreground in ("colorPrimary", "colorOnSurface", "colorOnSurfaceVariant")
                     for background in ("colorSurface", "colorSurfaceContainer", "colorSurfaceContainerHighest")]
            pairs += [("colorOnPrimary", "colorPrimary"), ("colorOnPrimaryContainer", "colorPrimaryContainer"),
                      ("colorOnSecondaryContainer", "colorSecondaryContainer")]
            for foreground, background in pairs:
                with self.subTest(theme=variant, foreground=foreground, background=background):
                    self.assertGreaterEqual(contrast(colors[foreground], colors[background]), 4.5)


if __name__ == "__main__":
    unittest.main()
