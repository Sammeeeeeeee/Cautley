"""Makes app/src/main/res/raw/hunch and nudge, which say how likely each app is to be opened next, and each thing to be done in one. Hunch.kt runs them, and goes on teaching them.
The hunch in there is still the one of 0.9.1, which learnt from LiveLab alone (git show 35e05a8:tools/hunch.py). On a real phone it is as good as the later ones, and leaves the dock alone more often.

    pip install torch
    python3 tools/hunch.py data app/src/main/res/raw

They learn from what people have given away about their own phones. All of it belongs in data:
    appusage.sql, call.sql and web_hashed.sql from https://yecl.org/livelab/traces.html, a year of 34 people's phones
    lsapp.tsv.gz from https://github.com/aliannejadi/LSApp
    total.csv from https://github.com/tsinghua-fib-lab/FingerTip-20K
    sms.csv and calls.csv from https://doi.org/10.6084/m9.figshare.7267433
With [1 2 3 4] after that it leaves out a quarter of them each time, and says for those how often the next one is the likeliest, or among the likeliest four or eight, and the same for what they use most.
"""
import bisect
import csv
import gzip
import pathlib
import re
import sys
from collections import defaultdict
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

import numpy as np
import torch
from torch import nn

BACK, VIEWS, MINUTE, DAY = 1000, 8, 1 / 1440, 86400
HOME, PHONE, BROWSER = "SpringBoard", "com.apple.mobilephone", "com.apple.mobilesafari"


def person(app, at, until, home, zone=timezone.utc, came=()):
    """What Hunch.kt knows of each moment. Times are in seconds, and in days from here on. [came] says when someone or something asked for an answer."""
    n = len(app)
    names, which = np.unique(app, return_inverse=True)
    here = [datetime.fromtimestamp(round(it), zone) for it in at]
    until = np.maximum(np.minimum(until, np.r_[at[1:], np.inf]), at) / DAY
    at = np.asarray(at) / DAY
    gap = np.maximum(0, at - np.r_[at[0] - 1, until[:-1]])
    fresh = gap > 3.5 / DAY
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
    back = {name: i for i, name in enumerate(names)}
    came = sorted((t / DAY, back[name]) for t, name in came if name in back)
    return dict(apps=len(names), at=torch.tensor(at), after=torch.tensor(after), came=torch.tensor([t for t, _ in came], dtype=torch.float64), whose=torch.tensor([it for _, it in came], dtype=torch.long),
                **{k: torch.tensor(np.asarray(v, "f4")) for k, v in floats.items()}, **{k: torch.tensor(np.asarray(v, "i8")) for k, v in whole.items()})


def deeds(rows, zone=timezone.utc, came=()):
    """The same for what was done: each takes half a minute, and it counts wherever it was done from."""
    at = np.array([it[0] for it in rows], float)
    return person(np.array([it[1] for it in rows]), at, at + 30, np.ones(len(rows), bool), zone, came)


def livelab(data):
    """Everybody twice: with all apps in use, and with only what was opened from the home screen, as when Android does not tell. And then whom they called and which sites they went to."""
    rows, calls, sites = defaultdict(list), defaultdict(list), defaultdict(list)
    for line in open(data / "appusage.sql", errors="replace"):
        if it := re.search(r"VALUES \((\d+), '([^']*)', '([^']*)', (-?\d+), (-?\d+)\)", line): rows[it[2]].append((int(it[4]), int(it[1]), it[3], max(0, int(it[5]))))
    for line in open(data / "call.sql", errors="replace"):
        if it := re.search(r"VALUES \('([^']*)', \d+, '([^']*)', (\d+), (-?\d+), (\d+)", line): calls[it[1]].append((int(it[3]), "call:" + it[2], int(it[4]), int(it[5]) & 1))
    for line in open(data / "web_hashed.sql", errors="replace"):
        if it := re.search(r"VALUES \('([^']*)', (\d+), \d+, 'https?://([^/']*)", line): sites[it[1]].append((int(it[2]), "site:" + (m[0] if (m := re.search(r"[0-9a-f]{32}", it[3])) else it[3])))
    told, alone, done, zone = [], [], [], ZoneInfo("America/Chicago")
    for who, mine in sorted(rows.items()):
        mine.sort()
        dialled, seen = sorted(it for it in calls[who] if it[3]), sorted(sites[who])
        moments, did, end = [], [], -1e12
        for i, (at, _, app, long) in enumerate(mine):
            home = i > 0 and mine[i - 1][2] == HOME and at - end <= 3
            start = mine[i - 1][0] if home else at
            if app != HOME: moments.append((app, start, at + long, home))
            if app == PHONE:
                next = min((it[0] for it in mine[i + 1:i + 6] if it[2] not in (HOME, app)), default=1e12)
                k = bisect.bisect_left(dialled, (at - 2,))
                if k < len(dialled) and dialled[k][0] <= at + 120 and dialled[k][0] < next: did.append((start, dialled[k][1]))
            if app == BROWSER:
                k = bisect.bisect_left(seen, (at - 2,))
                if k < len(seen) and seen[k][0] <= at + min(max(long, 5), 90): did.append((start, seen[k][1]))
            end = max(end, at + long)
        app, at, until, home = (np.array(it) for it in zip(*moments))
        told.append(person(app, at, until, home, zone))
        # Then an app seems to be in use until the home screen is back.
        homes = np.array([at for at, _, it, _ in mine if it == HOME] + [mine[-1][0] + DAY])
        alone.append(person(app[home], at[home], homes[np.searchsorted(homes, at[home], side="right")], np.ones(home.sum(), bool), zone))
        if len(did) > 60: done.append(deeds(did, zone, [(at, name) for at, name, long, out in calls[who] if not out and long == 0]))
    return told, alone, done


def lsapp(data):
    """It knows no home screen, so nobody can tell when somebody came back to the app they had just left. Elsewhere that is one in five, and here it may not seem to be none."""
    rows, all = defaultdict(list), []
    for line in gzip.open(data / "lsapp.tsv.gz", "rt", errors="replace"):
        it = line.rstrip("\n").split("\t")
        if len(it) == 5 and it[4] in ("Opened", "Closed") and it[2][:1] == "2": rows[it[0]].append((datetime.fromisoformat(it[2] + "+00:00").timestamp(), it[3], it[4] == "Opened"))
    for _, mine in sorted(rows.items()):
        mine.sort(key=lambda it: it[0])
        moments = []
        for at, app, opened in mine:
            if opened and not (moments and moments[-1][0] == app and at - moments[-1][2] <= 300): moments.append([app, at, at])
            elif moments and moments[-1][0] == app: moments[-1][2] = at
        if len(moments) < 400 or moments[-1][1] - moments[0][1] < 10 * DAY: continue
        app, at, until = (np.array(it) for it in zip(*moments))
        all.append(person(app, at, until, np.r_[True, app[1:] != app[:-1]]) | dict(blind=True))
    return all


def fingertip(data):
    """Which app, and what for."""
    rows = defaultdict(list)
    for it in csv.DictReader(open(data / "total.csv", encoding="utf-8-sig", errors="replace")):
        if re.fullmatch(r"\d{8}_\d{6}", it["time"]) and not re.search(r"launcher|com\.miui\.home|systemui|inputmethod|\.home$", it["app"]):
            rows[it["user_id"]].append((datetime.strptime(it["time"] + "+0000", "%Y%m%d_%H%M%S%z").timestamp(), it["app"], it["app"] + "|" + it["intentClass"]))
    rows = [sorted(it) for _, it in sorted(rows.items()) if len(it) >= 60]
    return [person(np.array([it[1] for it in mine]), at := np.array([it[0] for it in mine]), at + 60, np.ones(len(mine), bool)) for mine in rows], [deeds([(it[0], it[2]) for it in mine]) for mine in rows]


def copenhagen(data):
    """Whom they wrote to and called, and who had written or called and got no answer yet."""
    out, came, all = defaultdict(list), defaultdict(list), []
    for it in csv.DictReader(open(data / "sms.csv")):
        out[it["sender"]].append((int(it["timestamp"]), it["recipient"]))
        came[it["recipient"]].append((int(it["timestamp"]), it["sender"]))
    for it in csv.DictReader(open(data / "calls.csv")):
        out[it["caller"]].append((int(it["timestamp"]), it["callee"]))
        if int(it["duration"]) < 0: came[it["callee"]].append((int(it["timestamp"]), it["caller"]))
    for who, mine in sorted(out.items()):
        chats, last = [], 0
        for at, whom in sorted(mine):
            # As long as it goes on, it is one chat.
            if not (chats and chats[-1][1] == whom and at - last < 300): chats.append((at, whom))
            last = at
        if len(chats) >= 12 and len({it[1] for it in chats}) >= 4: all.append(deeds(chats, came=came[who]))
    return all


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


def waiting(who, i, back=60):
    """How lately each has asked for an answer without getting one: to an hour, and to a day."""
    asked, done = torch.full((len(i), who["apps"]), 60.), torch.full((len(i), who["apps"]), 60.)
    now = who["at"][i][:, None]
    if len(who["came"]):
        j = torch.searchsorted(who["came"], who["at"][i])[:, None] - torch.arange(1, back + 1)
        asked.scatter_reduce_(1, who["whose"][j.clamp(min=0)], torch.where(j >= 0, (now - who["came"][j.clamp(min=0)]).float(), 60.), "amin")
    j = i[:, None] - torch.arange(1, BACK + 1)
    done.scatter_reduce_(1, who["app"][j.clamp(min=0)], torch.where(j >= 0, (now - who["at"][j.clamp(min=0)]).float(), 60.), "amin")
    age = torch.where(asked < done, asked, 60.)
    return torch.stack([torch.exp(-age * 24), torch.exp(-age * 2)], -1)


class Nudge(Hunch):
    """The same for what is done, and it knows who is waiting."""
    def __init__(self):
        super().__init__()
        self.wait = nn.Parameter(torch.tensor([1., 1.]))
        self.new = nn.Parameter(torch.tensor(-2.))

    def forward(self, who, i, back=BACK):
        scores, known = super().forward(who, i, back)
        wait = waiting(who, i)
        scores = torch.where(known, scores, self.new) + wait @ self.wait
        known = known | (wait[..., 1] > .001)
        return scores.masked_fill(~known, -1e4), known


def asked(net, who, i, back=BACK):
    """What the [net] makes of all that could be known."""
    scores, known = net(who, i, back)
    if "blind" not in who: return scores, known
    known = known & (who["recent"][i][:, :1] != torch.arange(who["apps"]))
    return scores.masked_fill(~known, -1e4), known


def most(who, i, back=BACK):
    """What was opened from the home screen most of all, a fortnight ago half as much as now."""
    j = i[:, None] - torch.arange(1, back + 1)
    then = lambda it: who[it][j.clamp(min=0)]
    often = torch.zeros(len(i), who["apps"]).scatter_add_(1, then("app"), ((j >= 0) * then("home") * torch.exp2((then("at") - who["at"][i][:, None]).float() / 14)))
    return often, often > 0


def some(who, many, days, least):
    """Moments at which something was opened from the home screen."""
    all = torch.where((who["home"] > 0) & (who["at"] > who["at"][0] + days))[0]
    all = all[all > least]
    return all[torch.randperm(len(all))[:many]]


def taught(net, groups, steps, many=48):
    """Each of the [groups] has a share in the lessons, and in it everybody has the same."""
    groups = [(share, [(who, i) for who in all if len(i := some(who, 10 ** 6, 1, 8)) >= 8]) for share, all in groups]
    shares = torch.tensor([share for share, _ in groups])
    learn = torch.optim.AdamW(net.parameters(), 3e-3, weight_decay=1e-3)
    pace = torch.optim.lr_scheduler.OneCycleLR(learn, 3e-3, total_steps=steps + 1, pct_start=.15)
    for _ in range(steps):
        all = groups[torch.multinomial(shares, 1)][1]
        who, i = all[torch.randint(len(all), (1,))]
        i = i[torch.randint(len(i), (many,))]
        # Now and then there is little to go by, as on a new phone.
        scores, known = asked(net, who, i, BACK if torch.rand(1) > .2 else int(torch.randint(40, BACK, (1,))))
        right = who["app"][i]
        fair = known[torch.arange(len(i)), right]
        if fair.sum() < 4: continue
        learn.zero_grad()
        nn.functional.cross_entropy(scores[fair], right[fair]).backward()
        nn.utils.clip_grad_norm_(net.parameters(), 1)
        learn.step()
        pace.step()
    return net


@torch.no_grad()
def among(net, who, days, least, many=500):
    """How often the next one is the likeliest, and among the likeliest four and eight."""
    i = some(who, many, days, least)
    if len(i) < 5: return None
    places = []
    for part in i.split(128):
        scores, known = asked(net, who, part)
        right = who["app"][part][:, None]
        places.append(torch.where(known.gather(1, right), (scores > scores.gather(1, right)).sum(1, keepdim=True), 99))
    return [(torch.cat(places) < k).float().mean().item() * 100 for k in (1, 4, 8)]


def written(net):
    """All of it, in the order Hunch.kt reads it. What goes into a step comes first there, what comes out second."""
    out = []
    for it in [net.like[0], net.like[2], net.little, net.plain, *net.mind[::2]]:
        if it is net.little: out.append(it)
        else: out += [it.weight.T, torch.zeros(it.out_features) if it.bias is None else it.bias]
    if isinstance(net, Nudge): out += [net.wait, net.new]
    return b"".join(it.detach().numpy().astype(">f4").tobytes() for it in out)


if __name__ == "__main__":
    torch.set_num_threads(1)
    data = pathlib.Path(sys.argv[1])
    told, alone, done = livelab(data)
    opened, meant = fingertip(data)
    chats, others = copenhagen(data), lsapp(data)
    nets = {
        "hunch": (Hunch, 5000, {"LiveLab": (.35, told, 7, 50), "alone": (.15, alone, 7, 50), "LSApp": (.35, others, 3, 50), "FingerTip": (.15, opened, 3, 50)}),
        "nudge": (Nudge, 2500, {"LiveLab": (.45, done, 7, 50), "FingerTip": (.25, meant, 3, 30), "Copenhagen": (.3, chats, 4, 8)}),
    }
    for part in [int(it) - 1 for it in sys.argv[3:]] or [None]:
        for name, (kind, steps, groups) in nets.items():
            torch.manual_seed(0)
            net = taught(kind(), [(share, [who for k, who in enumerate(all) if k % 4 != part]) for share, all, _, _ in groups.values()], steps)
            if part is None: (pathlib.Path(sys.argv[2]) / name).write_bytes(written(net))
            else:
                for what, it in (name, net), ("most used", most):
                    print(part + 1, what, *(f"{group} {np.mean([found for who in all[part::4] if (found := among(it, who, days, least))], 0).round(1).tolist()}" for group, (_, all, days, least) in groups.items()), flush=True)
