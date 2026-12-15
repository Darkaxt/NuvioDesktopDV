# NuvioDV badge templates

Built offline for NuvioDV Desktop: how a badge pack draws a value it has no badge for (DD+, 5.1, a language...).
`index.json` maps a pack's import URL to its template file. Each template names a bundled font, its cap-height
ratio and, per slot, either a plate (left edge, background strip stretched under the value, right edge, in the
source badge's pixels) or lettering only (position, height and colour).
A plate with a repeating pattern outside the lettering (a clapperboard's stripes) also has a long `strip`
(`stripW` x `stripH` once its transparent rows are trimmed): the pattern tiled on its own period, which the app cuts to
the value's width instead of stretching the narrow middle column.
Plates are derived from the packs' own badge art with the lettering removed.
