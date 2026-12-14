"""Emoji list for Mirza's emoji panel (owner, 24 Nov: "the emoji need work").

Reads Unicode's emoji-test.txt (https://unicode.org/Public/emoji/15.1/emoji-test.txt, Unicode License v3) and writes
mirza/src/main/assets/emoji.tsv: one line per group (smileys, people, ...), a tab, then the group's emoji in
Unicode's keyboard order, space separated. Kept: fully-qualified emoji without a skin tone. The phone drops the ones
it cannot draw. Run: uv run python emoji.py <emoji-test.txt> (from this folder).
"""
import os
import sys

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "assets", "emoji.tsv")
GROUPS = {
    "Smileys & Emotion": "smileys",
    "People & Body": "people",
    "Animals & Nature": "nature",
    "Food & Drink": "food",
    "Activities": "activities",
    "Travel & Places": "travel",
    "Objects": "objects",
    "Symbols": "symbols",
    "Flags": "flags",
}
# Owner, 14 Dec 2026: one tab of Iranian-culture emoji, first after the recent ones. Standard Unicode only (the
# receiver sees them in its own font); hand-picked, in this order: Nowruz and the year's feasts (haft-sin, Chaharshanbe
# Suri, Sizdah-bedar, Yalda), food, fruit and nuts, religious and cultural, nature and animals (the Persian cheetah,
# Damavand, the desert, the sea), crafts, writing, music and games. 🍋 stands for ترنج.
# Left out: 🍷 🍺 🐷, 👍 👌 (rude in some places), 🥟 🍰 🍬 🍭 🚌 (weak link), the flag (in the flags tab), and every
# look-alike for what has no emoji (paisley, mina, khatam, landmarks, pomegranate): that needs custom art.
IRANIAN = "🌱 🐟 🐠 🍎 🧄 🪙 🥚 🍯 🪞 🕯️ 🌷 💐 🌸 🎁 🔥 🎆 🥄 🧺 🏞️ 🍉 🌌 🍚 🍢 🍖 🥩 🍗 🥙 🧆 🍲 🥘 🍛 🥣 🍜 🫘 🍳 🫓 🍞 🥔 🥕 🥬 🌿 🥗 🥒 🍅 🍆 🧅 🌶️ 🌽 🍠 🧀 🥛 🍮 🍪 🍦 🍨 🍵 🫖 ☕ 🍋 🍋‍🟩 🍊 🍇 🍈 🍑 🍐 🥭 🍒 🍓 🫐 🍌 🍍 🥝 🫒 🥜 🌰 🕌 🕋 🌙 ☪️ 📿 🤲 🙏 📖 🕊️ 💚 🧕 ⛺ 🖤 🏴 🚩 💧 🐑 🐪 🌹 🌺 🌲 🏔️ 🏜️ 🌊 ☀️ ☁️ 💨 🌬️ 🌪️ 🐆 🦁 🐎 🦚 🐈 🧶 🪡 🏺 🧿 📜 ✒️ 🖋️ 🎶 🎼 🎵 🪕 🎻 🥁 🪘 🪈 🎲 ♟️ 🪁 ❤️ ⚽ 🤼"
TONES = {chr(c) for c in range(0x1F3FB, 0x1F400)}


def main(path):
    groups, current = {}, None
    for line in open(path, encoding="utf-8"):
        if line.startswith("# group:"):
            current = GROUPS.get(line.split(":", 1)[1].strip())
            continue
        if current is None or line.startswith("#") or "; fully-qualified" not in line:
            continue
        emoji = "".join(chr(int(c, 16)) for c in line.split(";")[0].split())
        if not TONES & set(emoji):
            groups.setdefault(current, []).append(emoji)
    with open(OUT, "w", encoding="utf-8") as out:
        out.write("iranian\t" + IRANIAN + "\n")
        for key in GROUPS.values():
            out.write(key + "\t" + " ".join(groups[key]) + "\n")
    print({k: len(v) for k, v in groups.items()}, file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1])
