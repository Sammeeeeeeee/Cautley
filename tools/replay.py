"""Says how good the dock was for somebody, and how good it would have been with other nets. The file is what About › Debugging in the app exports. It is theirs, so it does not belong in here.

    python3 tools/replay.py "Cautley 2026-12-31.txt" [net ...]

The nets are files like app/src/main/res/raw/hunch, which it takes without any. What Habits.kt adds for habits is left out.
"""
import pathlib
import sys
from collections import defaultdict
from zoneinfo import ZoneInfo

import numpy as np
import torch

from hunch import Hunch, most, person


def read(file):
    """The other way round from written."""
    net, all = Hunch(), torch.tensor(np.fromfile(file, ">f4").astype("f4"))
    with torch.no_grad():
        for it in [net.like[0], net.like[2], net.little, net.plain, *net.mind[::2]]:
            if it is net.little:
                it.copy_(all[:len(it)])
                all = all[len(it):]
                continue
            wide, many = it.in_features, it.out_features
            it.weight.copy_(all[:wide * many].view(wide, many).T)
            if it.bias is not None: it.bias.copy_(all[wide * many:][:many])
            all = all[(wide + 1) * many:]
    return net


@torch.no_grad()
def replayed(net, who, i):
    """At which place of the dock and of what follows it each of the moments [i] would have been, and how much changed in the dock each time. As in Habits.kt, what is there stays unless something is clearly likelier."""
    places, moved, dock = [], 0, set()
    for part in i.split(128):
        scores, known = net(who, part, 2000)
        chances = scores / scores.sum(1, keepdim=True) if net is most else scores.softmax(1) * known
        for k, chance in zip(part.tolist(), chances.tolist()):
            more = .05 if who["at"][k] - who["at"][k - 1] < 600 / 86400 else .02
            order = sorted(range(len(chance)), key=lambda it: -(min(chance[it] + more, 2 * chance[it] + .003) if it in dock else chance[it]))
            places.append(order.index(who["app"][k]) + 1)
            moved += len(set(order[:4]) - dock) if dock else 0
            dock = set(order[:4])
    return np.array(places), moved / len(i)


if __name__ == "__main__":
    lines = defaultdict(list)
    for line in pathlib.Path(sys.argv[1]).read_text().splitlines()[1:]:
        what, *rest = line.split("\t")
        lines[what].append(rest)
    say = lambda what, places, more="": print(f"{what}: {len(places)} openings, {np.mean((places > 0) & (places < 5)):.1%} in the dock, {np.mean((places > 4) & (places < 13)):.1%} right after it{more}")
    if lines["shown"]: say("as it was", np.array([int(it[2]) for it in lines["shown"]]))
    at, until, home, _, app = zip(*lines["used"])
    who = person(np.array(app), np.array(at, float) / 1000, np.array(until, float) / 1000, np.array(home) == "true", ZoneInfo(lines["on"][0][0]))
    i = torch.where((who["home"] > 0) & (torch.arange(len(at)) > 50))[0]
    raw = pathlib.Path(__file__).parent.parent / "app/src/main/res/raw/hunch"
    for name, net in ("most used", most), *((it, read(it)) for it in sys.argv[2:] or [raw]):
        places, moved = replayed(net, who, i)
        say(name, places, f", {moved:.2f} new ones each time")
