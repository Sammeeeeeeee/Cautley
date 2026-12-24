"""
Cuts the clock's typefaces down to the letters a clock needs, with nothing left to vary but their weight.

    npm pack @fontsource-variable/{bricolage-grotesque,fraunces,unbounded,big-shoulders-display,doto}
    python3 tools/fonts.py <folder with the unpacked packages> app/src/main/res/font

Needs fonttools and brotli. All of them are under the SIL Open Font License.
"""
import sys
from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

FONTS = {
    "bricolage": ("bricolage-grotesque", "latin-standard", dict(opsz=96, wdth=75)),
    "fraunces": ("fraunces", "latin-full", dict(opsz=144, SOFT=100, WONK=0)),
    "unbounded": ("unbounded", "latin-wght", {}),
    "shoulders": ("big-shoulders-display", "latin-wght", {}),
    "doto": ("doto", "latin-full", dict(ROND=100)),
}
LETTERS = [*map(ord, " -.0123456789ıŒœ’"), *range(ord("A"), ord("Z") + 1), *range(ord("a"), ord("z") + 1), *range(0xC0, 0x100)]

source, into = sys.argv[1:]
for name, (package, cut, still) in FONTS.items():
    font = TTFont(f"{source}/{package}/package/files/{package}-{cut}-normal.woff2")
    if still:
        font = instancer.instantiateVariableFont(font, still)
    # Doto says nothing about the glyphs that stay the same.
    font["gvar"].variations = {name: font["gvar"].variations.get(name, []) for name in font.getGlyphOrder()}
    options = subset.Options(layout_features=["kern", "mark", "mkmk", "ccmp", "locl"], notdef_outline=True, name_IDs=[0, 1, 2, 3, 4, 5, 6, 13, 14])
    cutter = subset.Subsetter(options)
    cutter.populate(unicodes=LETTERS)
    cutter.subset(font)
    font.flavor = None
    font.save(f"{into}/{name}.ttf")
    print(name, [(a.axisTag, a.minValue, a.defaultValue, a.maxValue) for a in font["fvar"].axes], len(font.getBestCmap()), "letters")
