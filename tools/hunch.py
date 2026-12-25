"""Makes app/src/main/res/raw/hunch, which says how likely each app is to be opened next. Hunch.kt runs it.

    pip install torch
    curl -O https://yecl.org/livelab/traces/apps.tar.gz && tar xf apps.tar.gz
    python3 tools/hunch.py appusage.sql app/src/main/res/raw/hunch

It learns from LiveLab, a year of 34 people's phones: https://yecl.org/livelab/traces.html
With [1 2 3 4] after that it leaves out a quarter of them each time, and says how often the next app is among the likeliest four for those.
"""
import pathlib
import re
import sys
from datetime import datetime
from zoneinfo import ZoneInfo

import numpy as np
import torch
from torch import nn

BACK, VIEWS, MINUTE, HOME = 1000, 8, 1 / 1440, "SpringBoard"


def person(app, at, until, home):
    """What Hunch.kt knows of each moment. Times are in days."""
    n = len(app)
    names, which = np.unique(app, return_inverse=True)
    here = [datetime.fromtimestamp(round(it * 86400), ZoneInfo("America/Chicago")) for it in at]
    gap = np.maximum(0, at - np.r_[at[0] - 1, until[:-1]])
    fresh = gap > 3.5 / 86400
    woke = np.maximum.accumulate(np.where(fresh, np.arange(n), 0))
    after, soonest = np.full(n, np.inf), {}
    for i in reversed(range(n)):
        after[i] = soonest.get(which[i], np.inf)
        soonest[which[i]] = at[i]
    recent = np.stack([np.r_[np.full(min(k, n), -k), which[:-k]] for k in range(1, 6)], 1)
    minutes = lambda days: np.log(days * 1440 + .1)
    floats = dict(home=home, minute=[it.hour * 60 + it.minute + it.second / 60 for it in here], gap=minutes(gap), fresh=fresh,
                  spent=minutes(np.r_[0, np.maximum(0, until - at)[:-1]]), since=minutes(at - at[woke]))
    whole = dict(app=which, weekday=[it.weekday() for it in here], recent=recent)
    return dict(apps=len(names), at=torch.tensor(at), after=torch.tensor(after), **{k: torch.tensor(np.asarray(v, "f4")) for k, v in floats.items()}, **{k: torch.tensor(np.asarray(v, "i8")) for k, v in whole.items()})


def people(path):
    """Everybody twice: with all apps in use, and with only what was opened from the home screen, as when Android does not tell."""
    rows = {}
    for line in open(path, errors="replace"):
        if it := re.search(r"VALUES \((\d+), '([^']*)', '([^']*)', (-?\d+), (-?\d+)\)", line): rows.setdefault(it[2], []).append((int(it[4]), int(it[1]), it[3], max(0, int(it[5]))))
    told, alone = [], []
    for _, mine in sorted(rows.items()):
        mine.sort()
        moments, end = [], -1e12
        for i, (at, _, app, long) in enumerate(mine):
            home = i > 0 and mine[i - 1][2] == HOME and at - end <= 3
            if app != HOME: moments.append((app, mine[i - 1][0] if home else at, at + long, home))
            end = max(end, at + long)
        app, at, until, home = (np.array(it) for it in zip(*moments))
        told.append(person(app, at / 86400, until / 86400, home))
        # Then an app seems to be in use until the home screen is back.
        app, at = app[home], at[home]
        homes = np.array([at for at, _, it, _ in mine if it == HOME] + [mine[-1][0] + 86400])
        alone.append(person(app, at / 86400, np.minimum(homes[np.searchsorted(homes, at, side="right")], np.r_[at[1:], np.inf]) / 86400, np.ones(len(app), bool)))
    return told, alone


def bell(x): return torch.exp(-x ** 2 / 2)


class Hunch(nn.Module):
    def __init__(self):
        super().__init__()
        about = VIEWS + 9
        self.like = nn.Sequential(nn.Linear(27, 24), nn.ReLU(), nn.Linear(24, VIEWS))
        self.little = nn.Parameter(torch.full((VIEWS,), -2.3))
        self.plain = nn.Linear(about, 1, bias=False)
        self.mind = nn.Sequential(nn.Linear(about + 5, 32), nn.ReLU(), nn.Linear(32, 32), nn.ReLU(), nn.Linear(32, 1, bias=False))
        nn.init.zeros_(self.mind[-1].weight)
        nn.init.constant_(self.plain.weight, .45)

    def forward(self, who, i, back=BACK):
        """How likely every app is at each moment of [i], and which of them were opened from the home screen before."""
        j = i[:, None] - torch.arange(1, back + 1)
        there = j >= 0
        j = j.clamp(min=0)
        now = lambda it: who[it][i][:, None]
        then = lambda it: who[it][j]
        app, apps = then("app"), who["apps"]
        total = lambda it: torch.zeros(len(i), apps).scatter_add_(1, app, it * there)
        least = lambda it: torch.full((len(i), apps), 60.).scatter_reduce(1, app, it, "amin")
        age = (now("at") - then("at")).float().clamp(min=0)
        apart = (now("minute") - then("minute")).abs()
        apart = torch.minimum(apart, 1440 - apart)
        soon, around = bell(apart / 20), bell(apart / 60)
        kind, weekday = ((now("weekday") >= 5) == (then("weekday") >= 5)).float(), (now("weekday") == then("weekday")).float()
        mine, other = now("recent"), then("recent")
        before, earlier = (mine[..., 0] == other[..., 0]).float(), (mine[..., 1] == other[..., 1]).float()
        shared = ((mine[..., None] == other[:, :, None]) & (mine[..., None] >= 0)).any(-1).float()
        pause = bell((now("gap") - then("gap")) / .8)
        last = least(torch.where(there, age, 60.))
        rests = last.gather(1, app)
        over = then("after") < now("at")
        rest = torch.where(over, (then("after") - then("at")).float(), 0.)
        rested = over * bell((torch.log(rest + MINUTE) - torch.log(rests + MINUTE)) / .7)
        longer = (over & (rest >= rests)).float()
        home = then("home") * there
        x = torch.stack([
            torch.log(age + MINUTE) / 3, torch.exp(-age / .1), torch.exp(-age), torch.exp(-age / 7), age / 30, soon, around, bell(apart / 180), kind, weekday, soon * kind, around * kind, soon * weekday,
            before, earlier, before * earlier, shared[..., :3].mean(-1), shared.mean(-1), pause, before * pause, before * bell((now("spent") - then("spent")) / .8),
            (now("fresh") == then("fresh")).float(), bell(now("since") - then("since")), then("home"), rested, rested * around, longer,
        ], -1)
        like = torch.exp(self.like(x).clamp(-12, 12)) * there[..., None]
        like = torch.zeros(len(i), apps, VIEWS).scatter_add_(1, app[..., None].expand(-1, -1, VIEWS), like)
        often, opened = total(home * torch.exp2(-age / 14)), total(home)
        known = opened > 0
        share = (often + .02) / (often.sum(1, keepdim=True) + .02 * known.sum(1, keepdim=True))
        month = torch.exp2(-age / 30)
        about = torch.stack([
            torch.log(share) / 3, torch.log(last + MINUTE) / 3, torch.log(least(torch.where(home > 0, age, 60.)) + MINUTE) / 3, torch.log1p(opened) / 4, torch.log1p(total((age < 30 * MINUTE).float())),
            *((who["recent"][i][:, k:k + 1] == torch.arange(apps)).float() for k in range(3)), torch.log((total(rested * month) + .1) / (total(longer * month) + 1)) / 3,
        ], -1)
        little = torch.exp(self.little)
        about = torch.cat([torch.log((like + little * share[..., None]) / (like.sum(1, keepdim=True) + little)) / 3, about], -1)
        context = torch.stack([who["gap"][i] / 4, who["spent"][i] / 4, who["fresh"][i], who["since"][i] / 4, torch.log(often.sum(1) + 1) / 5], -1)
        scores = (self.plain(about) + self.mind(torch.cat([about, context[:, None].expand(-1, apps, -1)], -1)))[..., 0]
        return scores.masked_fill(~known, -1e4), known


def some(who, many, days, least):
    """Moments at which something was opened from the home screen."""
    all = torch.where((who["home"] > 0) & (who["at"] > who["at"][0] + days))[0]
    all = all[all > least]
    return all[torch.randperm(len(all))[:many]]


def taught(told, alone, rounds=3, many=5000):
    hunch = Hunch()
    lessons = lambda: [(who, part) for all, n in ((told, .7), (alone, .3)) for who in all for part in some(who, int(many * n), 1, 10).split(64)]
    learn = torch.optim.AdamW(hunch.parameters(), 3e-3, weight_decay=1e-3)
    pace = torch.optim.lr_scheduler.OneCycleLR(learn, 3e-3, total_steps=len(lessons()) * rounds + 20, pct_start=.15)
    for _ in range(rounds):
        all = lessons()
        for k in torch.randperm(len(all)):
            who, i = all[k]
            # Now and then there is little to go by, as on a new phone.
            scores, known = hunch(who, i, BACK if torch.rand(1) > .2 else int(torch.randint(40, BACK, (1,))))
            right = who["app"][i]
            fair = known[torch.arange(len(i)), right]
            learn.zero_grad()
            nn.functional.cross_entropy(scores[fair], right[fair]).backward()
            nn.utils.clip_grad_norm_(hunch.parameters(), 1)
            learn.step()
            pace.step()
    return hunch


@torch.no_grad()
def among(hunch, who, many=1500):
    i = some(who, many, 7, 50)
    return torch.cat([(hunch(who, part)[0].topk(4, 1)[1] == who["app"][part][:, None]).any(1) for part in i.split(256)]).float().mean().item()


def written(hunch):
    """All of it, in the order Hunch.kt reads it. What goes into a step comes first there, what comes out second."""
    out = []
    for it in [hunch.like[0], hunch.like[2], hunch.little, hunch.plain, *hunch.mind[::2]]:
        if it is hunch.little: out.append(torch.exp(it))
        else: out += [it.weight.T, torch.zeros(it.out_features) if it.bias is None else it.bias]
    return b"".join(it.detach().numpy().astype(">f4").tobytes() for it in out)


if __name__ == "__main__":
    told, alone = people(sys.argv[1])
    for part in sys.argv[3:]:
        rest = lambda all: [who for i, who in enumerate(all) if i % 4 != int(part) - 1]
        torch.manual_seed(0)
        hunch = taught(rest(told), rest(alone))
        print(part, *(f"{np.mean([among(hunch, who) for who in all[int(part) - 1::4]]):.4f}" for all in (told, alone)))
    if len(sys.argv) == 3:
        torch.manual_seed(0)
        pathlib.Path(sys.argv[2]).write_bytes(written(taught(told, alone)))
