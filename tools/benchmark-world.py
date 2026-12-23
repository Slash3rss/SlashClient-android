"""Makes the benchmark's world from any 26.x world: python tools/benchmark-world.py <world folder> <out.zip>
Always the same place, morning and weather, no mobs and nothing that grows, so two phones draw the same."""
import gzip, io, struct, sys, zipfile
SEED, SPAWN = 1454633685517262572, [16, 75, 0]
# the oldest version that has the benchmark: newer ones open its worlds, older ones refuse newer
VERSION, NAME = 4903, b"26.2"

def read(b):
    s = lambda f: struct.unpack('>' + f, b.read(struct.calcsize(f)))[0]
    text = lambda: b.read(s('H'))
    def value(t):
        if t < 7: return s(' bhiqfd'[t])
        if t == 7: return b.read(s('i'))
        if t == 8: return text()
        if t == 9: e = s('b'); return e, [value(e) for _ in range(s('i'))]
        if t == 10:
            d = {}
            while e := s('b'): k = text().decode(); d[k] = (e, value(e))
            return d
        return [s('iq'[t - 11]) for _ in range(s('i'))]
    assert s('b') == 10; text()
    return value(10)

def write(v):
    p = lambda f, *x: struct.pack('>' + f, *x)
    def value(t, x):
        if t < 7: return p(' bhiqfd'[t], x)
        if t == 7: return p('i', len(x)) + x
        if t == 8: return p('H', len(x)) + x
        if t == 9: return p('bi', x[0], len(x[1])) + b''.join(value(x[0], i) for i in x[1])
        if t == 10: return b''.join(p('b', e) + value(8, k.encode()) + value(e, i) for k, (e, i) in x.items()) + b'\0'
        return p('i', len(x)) + b''.join(p('iq'[t - 11], i) for i in x)
    return gzip.compress(b'\n\0\0' + value(10, v), mtime=0)

def put(d, **new):
    for k, x in new.items(): d[k] = (d[k][0], x)

world, out = sys.argv[1:]
load = lambda f: read(io.BytesIO(gzip.open(f'{world}/{f}').read()))
D = 'data/minecraft/'
level = load('level.dat'); data = level['Data'][1]
put(data, LevelName=b'SlashClient Quick Benchmark', GameType=1, Time=0, LastPlayed=0, allowCommands=1)
data.pop('singleplayer_uuid', None); data.pop('Player', None)
data.pop('version_history', None); put(data['Version'][1], Id=VERSION, Name=NAME)
put(data['spawn'][1], pos=SPAWN)
rules = load(D + 'game_rules.dat')
# only these: a rule that a version does not know could stop it
rules['data'] = (10, {f'minecraft:{k}': (1, 0) for k in ('advance_time', 'advance_weather', 'spawn_mobs', 'spawn_monsters', 'spawn_patrols', 'spawn_phantoms',
    'spawn_wandering_traders', 'random_tick_speed', 'respawn_radius', 'show_advancement_messages', 'spread_vines')})
clocks = load(D + 'world_clocks.dat')
for _, c in clocks['data'][1].values(): put(c, total_ticks=2000)
weather = load(D + 'weather.dat'); put(weather['data'][1], raining=0, thundering=0, clear_weather_time=1000000, rain_time=0, thunder_time=0)
gen = load(D + 'world_gen_settings.dat'); put(gen['data'][1], seed=SEED)
put(data, DataVersion=VERSION)
for d in (rules, clocks, weather, gen): put(d, DataVersion=VERSION)
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
    for name, v in {'level.dat': level, D + 'game_rules.dat': rules, D + 'world_clocks.dat': clocks, D + 'weather.dat': weather, D + 'world_gen_settings.dat': gen}.items():
        z.writestr(zipfile.ZipInfo(name), write(v))
