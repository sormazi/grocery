# DESIGN.md — Wingding design stack

Compiled Jan 2, 2027 by Avi Jr. from everything Avi sent (reels, Dec 25–Jan 2), originally carded for QQ Labs, copied to Grocery/Wingding at Avi's instruction with verdicts adapted for a consumer app. Companion to `UX.md` — `UX.md` governs anything a person sees and wins on conflict (44pt targets, contrast, reduced-motion, empty/loading/error states, one-thumb, undo over dialogs; tiebreaker: task completion > consistency > decoration). `AGENTS.md` rules also stand: all movement comes from `Motion.kt`, no debugging tools on screens people see.

Asana mirror: Reel Inbox card 1221951515211273 ("Grocery design stack"), Approved section. QQ original: card 1221841384110776.

Note on platform: Wingding is Android (Kotlin/Compose) plus a browser guest page. The web libraries below (GSAP, Lenis, Vanta, React Bits) apply to the guest page / landing surface only; in-app, their roles translate to Compose + `Motion.kt` equivalents. The style, effect, and UI-rule vocabulary applies everywhere.

## 1. Libraries + motion

- **Motion** — in-app, all movement comes from `Motion.kt` (AGENTS.md). Animate state changes, ~300ms spring ceiling. (Asana: Grocery animation stack 1221850781568350.)
- **GSAP** — guest/landing page only, not in-app.
- **Lenis** (darkroomengineering/lenis) — landing page smooth scroll only.
- **Vanta** (tengbao/vanta) — skip in-app (WebGL background = battery/perf cost); landing hero at most.
- **React Bits** (github.com/DavidHDev/react-bits, MIT) — copy-paste animated React components for the guest page; in-app, recreate the chosen effect in Compose rather than importing. Two or three effects max; verify bundle cost per component.
- Free only. Nothing public without Avi's review.

## 2. Effect vocabulary

From @charles.unemployed Part 2 (Dec 27). Ten named effects; Wingding verdicts:

- **Before/after hero — USE.** Empty fridge vs stocked, list vs done. Landing + onboarding.
- **Image accordion — USE.** Category browsing.
- **3D parallax — light use** on product cards.
- Liquid distortion, venom button, spiral gallery, particle portrait, ASCII animation, dither explosion — decoration; skip in-app, landing page at most.
- Exploded view — skip (QQ inventory piece).
- Prompts were comment-gated; do not comment on reels for them.

## 3. Design styles

From @charles.unemployed (Jan 2). Five named styles; Wingding verdicts (flipped vs QQ):

- **Bento — USE.** Rounded boxes, uniform gaps, one thing per box. Category/product grids.
- **Biomorphic — USE selectively.** Blobby, no corners; friendly consumer feel, soft cards/buttons. (Was skip for QQ.)
- **Japandi — possible.** Beige, tiny text, empty space; calm grocery aesthetic, but risks the generic AI-default look — differentiate with color/type. Tiny text still has to pass UX.md.
- **Bauhaus — accents only.** Circles/triangles/squares, red/blue/yellow; playful badges, not the system.
- **Utilitarian — skip.** Shipping-label aesthetic (barcodes, ruled lines, mono fonts, loud orange) is QQ's inventory identity, wrong for consumer warmth — except receipt/order-summary screens, where the label aesthetic fits.

## 4. Six UI rules

From @zeeuiux (Jan 2). Source caveat: Instagram player rendered black; rules from thumbnail + indexed summary of the same reel, not a verbatim frame read. All six apply to Wingding (QQ took only 1–3):

1. **Visual hierarchy** — one number/element dominates per screen (total, items left).
2. **8-point grid** — all spacing in multiples of 8.
3. **Type scale** — four font sizes total, no more.
4. **Full-bleed hero image** — food photography fills the screen (onboarding/home).
5. **Layered glass** — details float on translucent panels over imagery. Text contrast must stay legal per UX.md.
6. **Ambient light** — simulate the physical context (kitchen morning light, evening list-making).

Never prompt "make it modern" — use these specifics.

## 5. Footer, skills, existing cards

- **Footer vocabulary** (@charles.unemployed, Dec 26): oversized wordmark footer, link columns, newsletter row — landing page only.
- **Design skills assessment** (Felix card 1221840841616628, Reel Inbox Assess): Impeccable, Taste Skill, Frontend Design, Stop Slop, Diagram Design, etc. Pick 2–3 total across QQ + Wingding; install nothing until Avi approves. Taste + Impeccable are the Wingding judgment layer.
- **Existing Grocery cards:** animation stack 1221850781568350; UX audit 1221850782019391; Databuddy analytics 1221858946343721 (free tier, no personal data, no card — and per AGENTS.md, no item/list/member name or location in analytics, ever).
- This file is the design reference; those cards are the work.
