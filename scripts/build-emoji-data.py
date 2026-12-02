#!/usr/bin/env python3
"""Builds app/src/main/assets/emoji/emoji.tsv, the keyboard's emoji panel data.

Each line: group<TAB>emoji<TAB>tones<TAB>words. tones is 1 when the emoji takes a skin tone
(Fitzpatrick modifier), 0 otherwise; words are its Unicode name, lowercased, plus a few
search words of our own.

With no arguments it writes the hand-picked starter set below (no download needed; names
come from Python's own Unicode database). Given Unicode's emoji-test.txt (and optionally
CLDR's annotations/en.xml), it writes the full list in Unicode's order instead:

    scripts/build-emoji-data.py [emoji-test.txt [annotations-en.xml]]
"""
import sys
import unicodedata
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/emoji/emoji.tsv"

# The panel's groups, in order (its tabs follow them). A * after an emoji: it takes a skin tone.
STARTER = {
    "smileys": """😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 🫠 😉 😊 😇 🥰 😍 🤩 😘 😗 ☺️ 😚 😙 🥲 😋 😛 😜 🤪 😝 🤑
        🤗 🤭 🫢 🫣 🤫 🤔 🫡 🤐 🤨 😐 😑 😶 🫥 😏 😒 🙄 😬 😮‍💨 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧
        🥵 🥶 🥴 😵 🤯 🤠 🥳 🥸 😎 🤓 🧐 😕 🫤 😟 🙁 ☹️ 😮 😯 😲 😳 🥺 🥹 😦 😧 😨 😰 😥 😢 😭 😱
        😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 👿 💀 ☠️ 💩 🤡 👹 👺 👻 👽 🤖 😺 😸 😹 😻 😼 😽 🙀 😿 😾
        🙈 🙉 🙊 💋 💌 💘 💝 💖 💗 💓 💞 💕 💟 ❣️ 💔 ❤️ 🧡 💛 💚 💙 💜 🤎 🖤 🤍 💯 💢 💥 💫 💦 💨 💬 💭 💤""",
    "people": """👋* 🤚* 🖐️* ✋* 🖖* 🫱* 🫲* 👌* 🤌* 🤏* ✌️* 🤞* 🫰* 🤟* 🤘* 🤙* 👈* 👉* 👆* 🖕* 👇* ☝️* 🫵*
        👍* 👎* ✊* 👊* 🤛* 🤜* 👏* 🙌* 🫶* 👐* 🤲* 🤝 🙏* ✍️* 💅* 🤳* 💪* 🦾 🦵* 🦶* 👂* 👃* 🧠 👀 👁️ 👅 👄
        👶* 🧒* 👦* 👧* 🧑* 👱* 👨* 🧔* 👩* 🧓* 👴* 👵* 🙍* 🙎* 🙅* 🙆* 💁* 🙋* 🧏* 🙇* 🤦* 🤷*
        👮* 🕵️* 💂* 🥷* 👷* 🤴* 👸* 👳* 👲* 🧕* 🤵* 👰* 🤰* 🤱* 👼* 🎅* 🤶* 🦸* 🦹* 🧙* 🧚* 🧛* 🧜* 🧝* 🧞 🧟
        💆* 💇* 🚶* 🧍* 🧎* 🏃* 💃* 🕺* 👯 🧖* 🧗* 🤺 🏇* ⛷️ 🏂* 🏌️* 🏄* 🚣* 🏊* ⛹️* 🏋️* 🚴* 🚵* 🤸* 🤼 🤽* 🤾* 🤹* 🧘*
        👭 👫 👬 💏 💑 👪 🗣️ 👤 👥 👣""",
    "animals": """🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐻‍❄️ 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🪱 🐛
        🦋 🐌 🐞 🐜 🪰 🪲 🦟 🦗 🕷️ 🦂 🐢 🐍 🦎 🦖 🦕 🐙 🦑 🦐 🦞 🦀 🐡 🐠 🐟 🐬 🐳 🐋 🦈 🦭 🐊 🐅 🐆 🦓 🦍 🦧 🐘
        🦛 🦏 🐪 🐫 🦒 🦘 🦬 🐃 🐂 🐄 🐎 🐖 🐏 🐑 🦙 🐐 🦌 🐕 🐩 🦮 🐈 🐓 🦃 🦤 🦚 🦜 🦢 🦩 🕊️ 🐇 🦝 🦨 🦡 🦫 🦦 🦥
        🐁 🐀 🐿️ 🦔 🐾 🐉 🐲 🌵 🎄 🌲 🌳 🌴 🪵 🌱 🌿 ☘️ 🍀 🎍 🪴 🎋 🍃 🍂 🍁 🍄 🐚 🪨 🌾 💐 🌷 🌹 🥀 🌺 🌸 🌼 🌻
        🌞 🌝 🌛 🌜 🌚 🌕 🌙 🌎 🪐 💫 ⭐ 🌟 ✨ ⚡ ☄️ 🔥 🌪️ 🌈 ☀️ 🌤️ ⛅ 🌥️ ☁️ 🌦️ 🌧️ ⛈️ 🌩️ 🌨️ ❄️ ☃️ ⛄ 🌬️ 💨 💧 💦 ☔ 🌊""",
    "food": """🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🍆 🥑 🥦 🥬 🥒 🌶️ 🫑 🌽 🥕 🫒 🧄 🧅 🥔 🍠
        🥐 🥯 🍞 🥖 🥨 🧀 🥚 🍳 🧈 🥞 🧇 🥓 🥩 🍗 🍖 🌭 🍔 🍟 🍕 🫓 🥪 🥙 🧆 🌮 🌯 🫔 🥗 🥘 🫕 🥫 🍝 🍜 🍲 🍛 🍣
        🍱 🥟 🦪 🍤 🍙 🍚 🍘 🍥 🥠 🥮 🍢 🍡 🍧 🍨 🍦 🥧 🧁 🍰 🎂 🍮 🍭 🍬 🍫 🍿 🍩 🍪 🌰 🥜 🍯 🥛 🍼 ☕ 🫖 🍵
        🧃 🥤 🧋 🍶 🍺 🍻 🥂 🍷 🥃 🍸 🍹 🧉 🍾 🧊 🥄 🍴 🍽️ 🥣 🥡 🥢 🧂""",
    "activities": """⚽ 🏀 🏈 ⚾ 🥎 🎾 🏐 🏉 🥏 🎱 🪀 🏓 🏸 🏒 🏑 🥍 🏏 🪃 🥅 ⛳ 🪁 🏹 🎣 🤿 🥊 🥋 🎽 🛹 🛼 🛷 ⛸️ 🥌
        🎿 🏆 🥇 🥈 🥉 🏅 🎖️ 🏵️ 🎗️ 🎫 🎟️ 🎪 🎭 🩰 🎨 🎬 🎤 🎧 🎼 🎹 🥁 🪘 🎷 🎺 🪗 🎸 🪕 🎻 🎲 ♟️ 🎯 🎳 🎮 🎰 🧩
        🎃 🎆 🎇 🧨 🎈 🎉 🎊 🎁 🎀 🪅 🪩""",
    "travel": """🚗 🚕 🚙 🚌 🚎 🏎️ 🚓 🚑 🚒 🚐 🛻 🚚 🚛 🚜 🦯 🦽 🦼 🛴 🚲 🛵 🏍️ 🛺 🚨 🚔 🚍 🚘 🚖 🚡 🚠 🚟 🚃 🚋
        🚞 🚝 🚄 🚅 🚈 🚂 🚆 🚇 🚊 🚉 ✈️ 🛫 🛬 🛩️ 💺 🛰️ 🚀 🛸 🚁 🛶 ⛵ 🚤 🛥️ 🛳️ ⛴️ 🚢 ⚓ 🪝 ⛽ 🚧 🚦 🚥 🚏 🗺️ 🗿
        🗽 🗼 🏰 🏯 🏟️ 🎡 🎢 🎠 ⛲ ⛱️ 🏖️ 🏝️ 🏜️ 🌋 ⛰️ 🏔️ 🗻 🏕️ ⛺ 🛖 🏠 🏡 🏘️ 🏚️ 🏗️ 🏭 🏢 🏬 🏣 🏤 🏥 🏦 🏨 🏪
        🏫 🏩 💒 🏛️ ⛪ 🕌 🕍 🛕 🕋 ⛩️ 🛤️ 🛣️ 🗾 🎑 🏞️ 🌅 🌄 🌠 🎇 🎆 🌇 🌆 🏙️ 🌃 🌌 🌉 🌁""",
    "objects": """⌚ 📱 📲 💻 ⌨️ 🖥️ 🖨️ 🖱️ 🕹️ 💽 💾 💿 📀 📼 📷 📸 📹 🎥 📽️ 🎞️ 📞 ☎️ 📟 📠 📺 📻 🎙️ 🎚️ 🎛️ 🧭 ⏱️ ⏲️ ⏰
        🕰️ ⌛ ⏳ 📡 🔋 🪫 🔌 💡 🔦 🕯️ 🪔 🧯 🛢️ 💸 💵 💴 💶 💷 🪙 💰 💳 💎 ⚖️ 🪜 🧰 🪛 🔧 🔨 ⚒️ 🛠️ ⛏️ 🪚 🔩 ⚙️ 🪤 🧱
        ⛓️ 🧲 🔫 💣 🧨 🪓 🔪 🗡️ ⚔️ 🛡️ 🚬 ⚰️ 🪦 ⚱️ 🏺 🔮 📿 🧿 🪬 💈 ⚗️ 🔭 🔬 🕳️ 🩹 🩺 💊 💉 🩸 🧬 🦠 🧫 🧪 🌡️ 🧹 🪠
        🧺 🧻 🚽 🚰 🚿 🛁 🛀* 🧼 🪥 🪒 🧽 🪣 🧴 🛎️ 🔑 🗝️ 🚪 🪑 🛋️ 🛏️ 🛌* 🧸 🪆 🖼️ 🪞 🪟 🛍️ 🛒 🎁 🎈 🎏 🎀 🪄 🪅 🎊 🎉
        🎎 🏮 🎐 🧧 ✉️ 📩 📨 📧 💌 📥 📤 📦 🏷️ 🪧 📪 📫 📬 📭 📮 📯 📜 📃 📄 📑 🧾 📊 📈 📉 🗒️ 🗓️ 📆 📅 🗑️ 📇 🗃️
        🗳️ 🗄️ 📋 📁 📂 🗂️ 🗞️ 📰 📓 📔 📒 📕 📗 📘 📙 📚 📖 🔖 🧷 🔗 📎 🖇️ 📐 📏 🧮 📌 📍 ✂️ 🖊️ 🖋️ ✒️ 🖌️ 🖍️ 📝 ✏️
        🔍 🔎 🔏 🔐 🔒 🔓""",
    "symbols": """❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 ☮️ ✝️ ☪️ 🕉️ ☸️ ✡️ 🔯 🕎 ☯️ ☦️ 🛐 ⛎ ♈ ♉ ♊
        ♋ ♌ ♍ ♎ ♏ ♐ ♑ ♒ ♓ 🆔 ⚛️ ☢️ ☣️ 📴 📳 ✴️ 🆚 💮 🉐 ㊙️ ㊗️ 🅰️ 🅱️ 🆎 🆑 🅾️ 🆘 ❌ ⭕ 🛑 ⛔ 📛 🚫 💯 💢 ♨️
        🚷 🚯 🚳 🚱 🔞 📵 🚭 ❗ ❕ ❓ ❔ ‼️ ⁉️ 🔅 🔆 〽️ ⚠️ 🚸 🔱 ⚜️ 🔰 ♻️ ✅ 💹 ❇️ ✳️ ❎ 🌐 💠 Ⓜ️ 🌀 💤 🏧 🚾 ♿ 🅿️
        🚹 🚺 🚼 ⚧️ 🚻 🚮 🎦 📶 🈁 🔣 ℹ️ 🔤 🔡 🔠 🆖 🆗 🆙 🆒 🆕 🆓 0️⃣ 1️⃣ 2️⃣ 3️⃣ 4️⃣ 5️⃣ 6️⃣ 7️⃣ 8️⃣ 9️⃣ 🔟 🔢 #️⃣ *️⃣
        ⏏️ ▶️ ⏸️ ⏯️ ⏹️ ⏺️ ⏭️ ⏮️ ⏩ ⏪ ⏫ ⏬ ◀️ 🔼 🔽 ➡️ ⬅️ ⬆️ ⬇️ ↗️ ↘️ ↙️ ↖️ ↕️ ↔️ ↪️ ↩️ ⤴️ ⤵️ 🔀 🔁 🔂 🔄 🔃 🎵 🎶
        ➕ ➖ ➗ ✖️ 🟰 ♾️ 💲 💱 ™️ ©️ ®️ 〰️ ➰ ➿ 🔚 🔙 🔛 🔝 🔜 ✔️ ☑️ 🔘 🔴 🟠 🟡 🟢 🔵 🟣 ⚫ ⚪ 🟤 🔺 🔻 🔸 🔹 🔶
        🔷 🔳 🔲 ▪️ ▫️ ◾ ◽ ◼️ ◻️ 🟥 🟧 🟨 🟩 🟦 🟪 ⬛ ⬜ 🟫 🔈 🔇 🔉 🔊 🔔 🔕 📣 📢 💬 💭 🗯️ ♠️ ♣️ ♥️ ♦️ 🃏 🎴 🀄""",
    "flags": """🏁 🚩 🎌 🏴 🏳️ 🏳️‍🌈 🏳️‍⚧️ 🏴‍☠️ 🇺🇸 🇨🇦 🇲🇽 🇬🇧 🇮🇪 🇫🇷 🇩🇪 🇮🇹 🇪🇸 🇵🇹 🇳🇱 🇧🇪 🇨🇭 🇦🇹 🇸🇪 🇳🇴 🇩🇰 🇫🇮 🇮🇸
        🇵🇱 🇺🇦 🇬🇷 🇹🇷 🇮🇱 🇪🇬 🇿🇦 🇳🇬 🇰🇪 🇮🇳 🇵🇰 🇨🇳 🇯🇵 🇰🇷 🇹🇼 🇭🇰 🇸🇬 🇵🇭 🇻🇳 🇹🇭 🇮🇩 🇲🇾 🇦🇺 🇳🇿 🇧🇷 🇦🇷 🇨🇱
        🇨🇴 🇵🇪 🇨🇺 🇯🇲 🇵🇷 🇪🇺 🇺🇳""",
}

# Our own search words, beyond the names: what people type for these.
EXTRA = {
    "😂": "lol laugh crying", "🤣": "rofl laugh", "😭": "cry sob", "😍": "love heart eyes", "🥰": "love hearts",
    "😘": "kiss", "😊": "happy blush", "🙂": "smile", "😉": "wink", "😎": "cool sunglasses", "🤔": "think hmm",
    "🙄": "eyeroll", "😅": "sweat phew", "😬": "grimace yikes awkward", "🥲": "smile tear", "😢": "sad cry",
    "😡": "angry mad", "🤯": "mind blown", "🥳": "party celebrate", "😴": "sleep tired", "🤗": "hug", "🫠": "melt",
    "👍": "thumbs up yes ok like good", "👎": "thumbs down no dislike bad", "👏": "clap applause", "🙏": "pray please thanks thank you",
    "🙌": "hooray praise", "💪": "strong muscle flex", "👋": "wave hello hi bye", "👌": "ok perfect", "✌️": "peace victory",
    "🤞": "fingers crossed luck hope", "🫶": "heart hands love", "🤝": "handshake deal agree",
    "❤️": "heart love red", "💔": "broken heart", "🔥": "fire lit hot", "✨": "sparkles", "💯": "hundred perfect",
    "🎉": "party tada celebrate congrats", "🎂": "birthday cake", "🎁": "gift present", "☕": "coffee", "🍺": "beer",
    "🍷": "wine", "🍕": "pizza", "✅": "check done yes", "❌": "x no wrong cross", "⚠️": "warning caution",
    "👀": "eyes look watching", "💀": "skull dead dying lol", "😹": "cat lol", "🚀": "rocket launch ship", "💩": "poop",
}


def key(e):
    """An emoji without its variation selector, for looking it up."""
    return e.replace("️", "")


def name(e):
    """Its Unicode name (or, for a sequence, its first character's), lowercased."""
    cps = [c for c in e if c not in "️‍" and not 0x1F3FB <= ord(c) <= 0x1F3FF]
    if len(cps) == 2 and all(0x1F1E6 <= ord(c) <= 0x1F1FF for c in cps):
        return "flag " + "".join(chr(ord(c) - 0x1F1E6 + ord("a")) for c in cps)
    if len(e) >= 2 and e[-1] == "⃣":
        return "keycap " + e[0]
    try:
        return unicodedata.name(cps[0]).lower()
    except (ValueError, IndexError):
        return ""


def starter():
    rows = []
    for group, text in STARTER.items():
        seen = set()
        for tok in text.split():
            tones = tok.endswith("*")
            e = tok.rstrip("*")
            if e in seen:
                continue
            seen.add(e)
            words = " ".join(w for w in (name(e), EXTRA.get(e, "")) if w)
            rows.append((group, e, tones, words))
    return rows


GROUPS = {"Smileys & Emotion": "smileys", "People & Body": "people", "Animals & Nature": "animals",
          "Food & Drink": "food", "Activities": "activities", "Travel & Places": "travel",
          "Objects": "objects", "Symbols": "symbols", "Flags": "flags"}


def full(test_path, annotations_path=None):
    """Unicode's own list: fully-qualified emoji, skin-tone variants folded into their base."""
    words = {}
    if annotations_path:
        for a in ET.parse(annotations_path).getroot().iter("annotation"):
            if a.get("type") != "tts":
                words.setdefault(key(a.get("cp")), []).extend(w.strip() for w in a.text.split("|"))
    rows, toned, group = [], set(), None
    for line in Path(test_path).read_text(encoding="utf-8").splitlines():
        if line.startswith("# group:"):
            group = GROUPS.get(line.split(":", 1)[1].strip())
        if not group or line.startswith("#") or "; fully-qualified" not in line:
            continue
        e = "".join(chr(int(c, 16)) for c in line.split(";")[0].split())
        n = line.split("#", 1)[1].split(" ", 3)[-1].strip().lower()
        if any(0x1F3FB <= ord(c) <= 0x1F3FF for c in e):
            toned.add(key("".join(c for c in e if not 0x1F3FB <= ord(c) <= 0x1F3FF)))
            continue
        rows.append([group, e, False, " ".join([n] + words.get(key(e), []) + [EXTRA.get(e, "")]).strip()])
    for r in rows:
        r[2] = key(r[1]) in toned
    return [tuple(r) for r in rows]


def main():
    rows = full(*sys.argv[1:3]) if len(sys.argv) > 1 else starter()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8") as f:
        for group, e, tones, words in rows:
            f.write(f"{group}\t{e}\t{1 if tones else 0}\t{words}\n")
    print(f"{len(rows)} emoji -> {OUT}")


if __name__ == "__main__":
    main()
