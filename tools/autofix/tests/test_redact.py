import json
import pathlib
import unittest

from autofix import redact

DATA = json.loads((pathlib.Path(__file__).parent / "redaction_cases.json").read_text())


class Redact(unittest.TestCase):
    def test_shared_cases(self):
        for case in DATA["cases"]:
            with self.subTest(case["in"]):
                self.assertEqual(case["out"], redact.rules(case["in"], DATA["own"]))

    def test_twice_changes_nothing_more(self):
        for case in DATA["cases"]:
            self.assertEqual(case["out"], redact.rules(redact.rules(case["in"], DATA["own"]), DATA["own"]))

    def test_the_reader_takes_out_names_everywhere(self):
        ask = lambda _: 'Sure: {"title": "Morgan becomes Organ", "personal": ["Morgan"]}'
        self.assertEqual(("[removed] becomes Organ", "It types Organ for [removed]"), redact.publishable("It types Organ for Morgan", ask=ask))

    def test_nothing_is_published_without_the_reader(self):
        for answer in ("", "I can't", '{"title": 3}', '{"personal": []}'):
            with self.assertRaises(redact.NotChecked):
                redact.publishable("x", ask=lambda _: answer)

    def test_marks_that_cant_be_trusted_keep_it_unpublished(self):
        for personal in ('"Morgan"', '["Morgn"]', '[3]', 'null', '["M"]'):
            with self.assertRaises(redact.NotChecked, msg=personal):
                redact.publishable("It types Organ for Morgan", ask=lambda _: '{"title": "t", "personal": %s}' % personal)

    def test_marks_in_other_spacing_or_already_out_are_fine(self):
        ask = lambda _: '{"title": "t", "personal": ["Morgan  Lee", "[email]", "Lee"]}'
        self.assertEqual("Mail [removed] at [email]", redact.publishable("Mail Morgan\nLee at a@example.com", ask=ask)[1])

    def test_overlapping_names_go_as_one(self):
        for personal in ('["Mary Ann", "Ann Example"]', '["Ann", "Mary Ann Example"]', '["Example", "Mary Ann", "Ann"]'):
            ask = lambda _: '{"title": "Mary Ann Example is split", "personal": %s}' % personal
            title, text = redact.publishable("It splits Mary Ann Example in two", ask=ask)
            for part in ("Mary", "Ann", "Example"):
                self.assertNotIn(part, title + text)
            self.assertTrue(text.startswith("It splits [removed]") and text.endswith(" in two"), text)

    def test_a_name_goes_also_where_its_joined_to_something(self):
        ask = lambda _: '{"title": "t", "personal": ["Morgan", "Ann"]}'
        text = redact.publishable("Morgan, #teammorgan, MorganLee, Ann, AnnLee and the channel", ask=ask)[1]
        self.assertEqual("[removed], #team[removed], [removed]Lee, [removed], [removed]Lee and the channel", text)

    def test_the_title_is_checked_too(self):
        ask = lambda _: '{"title": "Mail to a@b.example.com fails", "personal": []}'
        self.assertEqual("Mail to [email] fails", redact.publishable("x", ask=ask)[0])


if __name__ == "__main__":
    unittest.main()
