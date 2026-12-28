"""Original seamless 16x16 pixel litter textures, generated without copying canopy art/assets."""
import hashlib
import random
import struct
import zlib

# Distinct soil/dead-leaf palettes and shape profiles. All colors are original RGB choices;
# no texture sampling, no vanilla source image read. Green-brown where leaves remain fresh,
# rust/gold for dried broad leaves, pink/faded blossoms for cherry and flowering azalea.
SPECIES = {
    "oak": ("lobed", ("4e3521","6f492a","956132","b77c3d","d3a35c")),
    "spruce": ("needle", ("363623","514b2e","77613b","9c824e","bc9e65")),
    "birch": ("oval", ("59472a","776030","ae8133","d3a644","edc875")),
    "jungle": ("broad", ("3c3920","55552a","7a7637","a38b46","c4ab67")),
    "acacia": ("lance", ("542d20","793c25","a65630","c57540","dc9b61")),
    "dark_oak": ("lobed", ("33261f","503426","76462e","945c3a","b1814c")),
    "mangrove": ("lance", ("47372d","684637","8a5d43","a67b54","c1a46e")),
    "cherry": ("oval", ("56343a","86494e","b36c72","d28a8c","ebbfaf")),
    "azalea": ("broad", ("414029","555d32","7b8240","a2a25b","c7c17b")),
    "flowering_azalea": ("flower", ("463c2c","5e6137","838c4e","a2a863","c681a1")),
}
# Pixels 0 are transparent within the *motif*, not in the final opaque pile.
MOTIFS = {
    "lobed": ("01100","12210","12321","01210","00100"),
    "oval": ("0010","0121","1231","1220","0100"),
    "broad": ("01110","12221","12321","01220","00100"),
    "lance": ("00010","00121","01230","12300","11000"),
    "needle": ("00013","00120","01200","12000","10000"),
    "flower": ("01100","12210","12321","01210","00100"),
}
SIZE = 16

def color(value):
    return tuple(bytes.fromhex(value))

def png(rows):
    """Small deterministic RGB PNG; no Pillow/asset downloads."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind+data)&0xffffffff)
    raw=b"".join(b"\0"+bytes(c for pixel in row for c in pixel) for row in rows)
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",SIZE,SIZE,8,2,0,0,0))
            +chunk(b"IDAT",zlib.compress(raw,9))+chunk(b"IEND",b""))

def texture(species, side):
    profile, hex_palette=SPECIES[species]
    palette=list(map(color,hex_palette))
    rng=random.Random(int.from_bytes(hashlib.sha256((species+("side" if side else "top")).encode()).digest()[:8],"big"))
    rows=[[palette[0 if rng.random()<.72 else 1] for _ in range(SIZE)] for _ in range(SIZE)]
    if side:
        # A cut through compact layered leaves: horizontal fragments and tiny cross-section flecks.
        for y in range(SIZE):
            for _ in range(6):
                x=rng.randrange(SIZE)
                length=rng.randint(2,6 if profile=="needle" else 4)
                shade=rng.choice((1,2,2,3))
                for dx in range(length):
                    rows[y][(x+dx)%SIZE]=palette[shade]
                if rng.random()<.45:
                    rows[y][(x+length//2)%SIZE]=palette[4 if profile in ("flower","oval") else 3]
    else:
        motif=MOTIFS[profile]
        for _ in range(35 if profile=="needle" else 16):
            ox,oy=rng.randrange(SIZE),rng.randrange(SIZE)
            rot=rng.randrange(4)
            accent=rng.random()<(.24 if profile=="flower" else .11)
            for y,line in enumerate(motif):
                for x,v in enumerate(line):
                    if v=="0":continue
                    if rot==0:rx,ry=x,y
                    elif rot==1:rx,ry=-y,x
                    elif rot==2:rx,ry=-x,-y
                    else:rx,ry=y,-x
                    shade=int(v)
                    if accent and (shade==3 or (profile=="flower" and shade==2 and (x+y)%3==0)):shade=4
                    rows[(oy+ry)%SIZE][(ox+rx)%SIZE]=palette[shade]
    return png(rows)

def write_textures(root):
    out=root/"textures/block/leaf_litter"
    out.mkdir(parents=True,exist_ok=True)
    for species in SPECIES:
        for side in (False,True):
            (out/f"{species}_{'side' if side else 'top'}.png").write_bytes(texture(species,side))
