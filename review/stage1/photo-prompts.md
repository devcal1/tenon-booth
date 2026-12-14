# Photo prompts for the Stage 1 mockups

Generate these in any image tool (ChatGPT, Midjourney, Firefly…) and save them as **JPGs** in `review/stage1/photos/` using the file names below. The prototype (`screens.html`) picks them up on reload; any missing file falls back to the drawn placeholder. The folder is gitignored, so nothing goes into the public repo.

**Size:** 4:3 landscape, ideally 1600×1200 (the booth camera's resolution). The lifestyle shots (L1–L3) are 16:10.

**Keeping a group consistent:** generate pose 1, then in the same chat ask for "the same three people, same clothes, same setting, now …" for each next pose. In Midjourney, use the first image as a character/style reference.

## Shared style (paste at the start of every booth-camera prompt)
> Photorealistic photo taken by a tablet's front camera mounted at eye level about one metre away, inside a small photo booth. People are seated close together on a bench, framed from the chest up, looking into the camera. Plain warm off-white curved wall behind them, soft even frontal LED light with a warm tone, slight wide-angle look. Natural skin texture, real candid expressions, a little softness like a modest tablet camera, not a studio portrait. No text, no logos, no props unless stated, no visible camera. 4:3 landscape.

## Group A: the session (3 friends, late 20s, night out at a bar)
Cast: a woman with curly dark hair in a mustard top; a man with a short beard in a navy shirt; a woman with a blonde bob in a green dress. A mix of backgrounds, as you'd see in an Australian city bar.

| File | Prompt (after the shared style) |
|---|---|
| `a1.jpg` | Pose 1, "classic": all three smiling at the camera, heads tilted together. |
| `a2.jpg` | Pose 2, "silly faces": tongues out, crossed eyes, one doing bunny ears. |
| `a3.jpg` | Pose 3, "squish": squeezed cheek to cheek, laughing, one arm around everyone. |
| `a4.jpg` | Pose 4, "candid": mid-laugh, looking at each other, slightly blurred motion. |
| `a1r.jpg` … `a4r.jpg` | Retake of each pose: same idea, slightly different expressions (one person had blinked). Optional. |

## Group B: sample cards on the attract screen (3 mates at mini golf, early 20s)
Cast: a tall young man in a white cap and a striped polo; a young woman with long black hair in a red hoodie; a young woman with braids in a denim jacket. Casual daytime vibe.

| File | Prompt |
|---|---|
| `b1.jpg` | All three grinning, two doing peace signs. |
| `b2.jpg` | Pretending to be shocked, mouths open. |
| `b3.jpg` | The guy is squeezed in the middle; the girls are laughing at him. |
| `b4.jpg` | All three blowing a kiss at the camera. |

## Group C: sample cards (an older couple plus a friend at a wine bar, 50s–60s)
Cast: a grey-haired man in a linen shirt; a woman with silver hair and red glasses; a friend with short dark hair in a black top.

| File | Prompt |
|---|---|
| `c1.jpg` | Warm smiles, glasses of red wine raised. |
| `c2.jpg` | The couple kissing on the cheek while the friend rolls her eyes and laughs. |
| `c3.jpg` | All three laughing hard, eyes half closed. |
| `c4.jpg` | Serious "album cover" faces, arms crossed. |

## Lifestyle shots: people enjoying the booth (for attract screens and the pitch)
No shared style for these. Booth description to include:
> A freestanding walk-in photo booth: glossy white cabinet with softly rounded corners, a tall arched doorway with a dark velvet curtain partly drawn, warm light glowing from inside. No text or logos on the booth.

| File | Prompt |
|---|---|
| `l1.jpg` | The booth in a lively cocktail bar at night, warm moody lighting. Two friends are laughing as they pull the curtain aside to squeeze in, and a third waits outside holding a drink. Photorealistic, 35 mm, shallow depth of field, 16:10. |
| `l2.jpg` | Close-up of three friends just outside the booth in a bar, looking at two small freshly printed 4×3 photo cards and laughing. Each card shows three photos stacked. Photorealistic, warm light, 16:10. |
| `l3.jpg` | Side view through the half-open curtain: four friends squeezed onto a bench inside the booth, mid-laugh, faces lit by the screen glow. Photorealistic, candid, 16:10. |

Tips: tell the tool "no text" if it adds signs. If hands or faces come out odd, regenerate rather than fix. Use only invented people, never a real person's likeness.
