# NuvioDV badge templates

Built offline for NuvioDV Desktop: how a badge pack draws a value it has no badge for (DD+, 5.1, a language...).
`index.json` maps a pack's import URL to its template file. Each template names a bundled font, its cap-height
ratio and, per slot, either a plate (left edge, background strip stretched under the value, right edge, in the
source badge's pixels) or lettering only (position, height and colour).
Plates are derived from the packs' own badge art with the lettering removed.
