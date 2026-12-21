"""Extrude the opaque outer pixels of the Classic skin on the original six bones."""
import base64
import json
from pathlib import Path
from uuid import NAMESPACE_URL, uuid5

from PIL import Image

root = Path(__file__).resolve().parents[1] / 'art/characters/phoenix-cyclops'
folder = root / 'skin'
png = folder / 'PhoenixCyclops-64.png'
skin = Image.open(png)
assert skin.mode == 'RGBA' and skin.size == (64, 64)
uv = json.loads((folder / 'skin-review.json').read_bytes())['uv']
model = json.loads((root / 'Original.bbmodel').read_bytes())
model['meta']['box_uv'] = False
model.update(name='PhoenixPixel', resolution={'width': 64, 'height': 64})
bones = {g['name']: g for g in model['groups']}
nodes = {n['uuid']: n for n in model['outliner'] + model['outliner'][0]['children']}
parts = ['head', 'body', 'rightArm', 'leftArm', 'rightLeg', 'leftLeg']
sides = dict(north='front', south='back', east='right', west='left', up='top', down='bottom')


def uid(name):
    return str(uuid5(NAMESPACE_URL, 'phoenix-pixel/' + name))


def tex(x, y, w, h, face):
    u, v = x + w, y + h
    rect = [u, v, x, y] if face == 'up' else [u, y, x, v] if face == 'down' else [x, y, u, v]
    return dict(texture=0, uv=rect)


def height(part, side, x, y):
    # Depth in model pixels. The lens sits one step inside the raised gold frame.
    if part == 'head':
        return 0 if side == 'front' else .5
    if part == 'body':
        return .5 if side == 'front' and 2 <= x <= 5 and y < 8 else .25
    if side == 'top':
        return .5
    if side == 'bottom':
        return 0
    if 'Arm' in part and y < 6:
        return .75 if side in ('left', 'right') else .5
    return .5 if side == 'front' and ('Leg' in part and y in (5, 6, 11)) else .25


def strips(part, side, rect):
    # Merge contiguous pixels into rectangular prisms with the original UVs.
    u, v, w, h = rect
    grid = [[height(part, side, x, y) if skin.getpixel((u+x, v+y))[3] else 0
             for x in range(w)] for y in range(h)]
    mirror = part.startswith('left')
    if mirror:
        for row in grid:
            row.reverse()
    for y, row in enumerate(grid):
        for x, d in enumerate(row):
            if not d:
                continue
            i, j = x + 1, y + 1
            while i < w and row[i] == d:
                i += 1
            while j < h and all(p == d for p in grid[j][x:i]):
                j += 1
            for r in grid[y:j]:
                r[x:i] = [0] * (i-x)
            yield w-i if mirror else x, y, i-x, j-y, d


def relief(cube, face, rect, x, y, w, h, d):
    a, b, c = cube['from']
    A, B, C = cube['to']
    lo, hi = {
        'north': ([A-x-w, B-y-h, c-d], [A-x, B-y, c]),
        'south': ([a+x, B-y-h, C], [a+x+w, B-y, C+d]),
        'east': ([A, B-y-h, C-x-w], [A+d, B-y, C-x]),
        'west': ([a-d, B-y-h, c+x], [a, B-y, c+x+w]),
        'up': ([A-x-w, B, C-y-h], [A-x, B+d, C-y]),
    }[face]
    u, v = rect[0]+x, rect[1]+y
    # Exposed edges sample the boundary pixels of their own strip.
    maps = {f: tex(u, v, 1, 1, f) for f in sides}
    if face != 'up':
        left, right = {'north': ('east', 'west'), 'east': ('south', 'north'),
                       'south': ('west', 'east'), 'west': ('north', 'south')}[face]
        maps[left] = tex(u, v, 1, h, left)
        maps[right] = tex(u+w-1, v, 1, h, right)
        maps['up'] = tex(u, v, w, 1, 'up')
        maps['down'] = tex(u, v+h-1, w, 1, 'down')
    else:
        maps['north'] = tex(u, v+h-1, w, 1, 'north')
        maps['south'] = tex(u, v, w, 1, 'south')
        maps['east'] = tex(u, v, 1, h, 'east')
        maps['west'] = tex(u+w-1, v, 1, h, 'west')
        maps['east']['rotation'] = 270
        maps['west']['rotation'] = 90
    maps[face] = tex(u, v, w, h, face)
    inner = {'north': 'south', 'south': 'north', 'up': 'down', 'east': 'west', 'west': 'east'}
    maps[inner[face]] = tex(u, v, w, h, inner[face])
    col = rect[2]-x-w if cube['name'].startswith('Left') else x
    name = f"{cube['name']} {sides[face]} {col},{y}"
    return {'name': name, 'uuid': uid(name), 'type': 'cube', 'from': lo, 'to': hi,
            'origin': cube['origin'], 'visibility': True, 'box_uv': False, 'autouv': 0, 'faces': maps}


model['elements'] = model['elements'][:6]
for part, cube in zip(parts, model['elements'][:]):
    bone = bones[cube['name']]
    if 'Leg' in part:
        center = 2 if part == 'rightLeg' else -2
        cube['from'][0], cube['to'][0] = center-2, center+2
        bone['origin'][0] = center
    bone['visibility'] = True
    cube.update(origin=bone['origin'], visibility=True, box_uv=False, faces={})
    node = nodes[bone['uuid']]
    node.update(isOpen=False, children=[cube['uuid']])
    for face, side in sides.items():
        boxes = uv[part+'.'+side]
        cube['faces'][face] = tex(*boxes['base'], face)
        # No plates between touching limbs, or beneath the feet.
        if ((part.startswith('right') and side == 'left') or
                (part.startswith('left') and side == 'right') or
                (part == 'body' and side not in ('front', 'back'))):
            continue
        for strip in strips(part, side, boxes['outer']):
            block = relief(cube, face, boxes['outer'], *strip)
            model['elements'].append(block)
            node['children'].append(block['uuid'])

# Two stepped gold rails surround a recessed red slit. Sample the actual visor pixels.
head = nodes[bones['Head']['uuid']]
u, v, _, _ = uv['head.front']['outer']
for sign, side in [(1, 'Right'), (-1, 'Left')]:
    for label, y, h, x, row, span, z in [
        ('Brow', .375, .625, 3, 3, .16, -4.75),
        ('Ruby', -.375, .75, 3, 4, .16, -4.625),
        ('Rim', -1, .625, 1, 4, -.15, -4.75),
    ]:
        name = side + ' ' + label
        x1, x2 = sorted((-span*sign, 4.5*sign))
        # Offset the join by a small fraction of a pixel to avoid coplanar surfaces.
        front = z if sign == 1 else z + .055
        faces = {f: tex(u+x, v+row, 1, 1, f) for f in sides}
        if label == 'Ruby':
            faces['north'] = tex(u+3, v+4, 2, 1, 'north')
        cube = {'name': name, 'uuid': uid(name), 'type': 'cube', 'from': [x1, 27+y, front],
                'to': [x2, 27+y+h, -3.99 if sign == 1 else -3.93], 'origin': [0, 27, 0], 'rotation': [0, 0, 22.5*sign],
                'visibility': True, 'box_uv': False, 'autouv': 0, 'faces': faces}
        model['elements'].append(cube)
        head['children'].append(cube['uuid'])

model['textures'] = [dict(name=png.name, path='', id='0', uuid=uid('skin'), width=64, height=64,
                          uv_width=64, uv_height=64, internal=True, visible=True,
                          source='data:image/png;base64,'+base64.b64encode(png.read_bytes()).decode())]
assert len(set(e['uuid'] for e in model['elements'])) == len(model['elements'])
print(len(model['elements']), 'cubes')
(folder / 'PhoenixPixel.bbmodel').write_bytes(json.dumps(model, separators=(',', ':')).encode())
