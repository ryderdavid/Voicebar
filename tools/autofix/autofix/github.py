"""GitHub through the gh command and the owner's login on this Mac."""
import json
import re

from .shell import Failed, stdout

MARK = "<!-- voicebar-report:%s -->"


class GitHub:
    def __init__(self, config):
        self.repo, self.owner, self.label = config.repo, config.owner, config.label

    def _gh(self, *args):
        return stdout(["gh", *args])

    def _issues(self, *args):
        return json.loads(self._gh("issue", "list", "-R", self.repo, "--label", self.label, "--json",
                                   "number,title,body,author,state,labels,createdAt", *args))

    def file(self, report_id, title, body):
        """The issue's number; the one that exists already when this report was filed before."""
        mark = MARK % report_id
        # every issue the owner ever opened, whatever its label is now; GitHub's search would lag behind
        pages = self._gh("api", "--paginate", f"repos/{self.repo}/issues?creator={self.owner}&state=all&per_page=100", "--jq", ".[] | [.number, .body] | @json")
        for number, there in map(json.loads, filter(None, pages.split("\n"))):
            if mark in (there or ""):
                return number
        url = self._gh("issue", "create", "-R", self.repo, "--title", title, "--label", self.label, "--body", body + "\n\n" + mark)
        return int(url.strip().rsplit("/", 1)[1])

    def _ours(self, issue):
        return issue["author"]["login"] == self.owner and any(label["name"] == self.label for label in issue["labels"])

    def open_issues(self):
        """The owner's open issues with the label, oldest first. Anyone else's never appear here."""
        return sorted((i for i in self._issues("--state", "open", "--limit", "100") if self._ours(i)), key=lambda i: i["number"])

    def is_open(self, number):
        return self._gh("issue", "view", str(number), "-R", self.repo, "--json", "state", "--jq", ".state").strip() == "OPEN"

    def comment(self, number, text):
        """Says [text] once."""
        there = self._gh("issue", "view", str(number), "-R", self.repo, "--json", "comments", "--jq", ".comments[].body")
        if text not in there:
            self._gh("issue", "comment", str(number), "-R", self.repo, "--body", text)

    def owner_comments(self, number):
        found = json.loads(self._gh("issue", "view", str(number), "-R", self.repo, "--json", "comments"))["comments"]
        return [c["body"] for c in found if c["author"]["login"] == self.owner]

    def close(self, number):
        self._gh("issue", "close", str(number), "-R", self.repo, "--reason", "completed")

    def release(self, tag):
        """The release's assets by name, or None when there is no such release."""
        try:
            found = json.loads(self._gh("release", "view", tag, "-R", self.repo, "--json", "assets,isDraft"))
        except Failed as error:
            if "not found" in error.output:
                return None
            raise
        return None if found["isDraft"] else [a["name"] for a in found["assets"]]

    def newest(self, tag):
        """Whether no newer version is released: one that was held up mustn't push it from its place."""
        def parts(name):
            return tuple(map(int, re.findall(r"\d+", name)[:3]))
        return all(parts(r["tagName"]) < parts(tag) for r in json.loads(self._gh("release", "list", "-R", self.repo, "--limit", "30", "--json", "tagName")))

    def upload(self, tag, files):
        self._gh("release", "upload", tag, *map(str, files), "-R", self.repo, "--clobber")

    def publish(self, tag, sha, title, notes, files):
        self._gh("release", "create", tag, *map(str, files), "-R", self.repo, "--target", sha, "--title", title, "--notes", notes, f"--latest={str(self.newest(tag)).lower()}")
