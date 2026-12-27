# UX.md — interface rules

Read this before designing or revising any UI. When you finish a screen,
name which rules drove the layout. Goal: minimize confusion, effort, and
mistakes; help the user finish their task as fast as possible.

Tiebreaker when rules conflict: task completion > consistency > decoration.
Never apply these mechanically.

## Choices and structure
- One clear purpose per screen. Remove irrelevant or low-priority options.
- Break complicated decisions and long content into small steps/groups.
- Recommend an option when the user may struggle to choose.
- Preselect the safest, most common option. Defaults must be easy to change
  and never create unexpected commitments.
- Show essentials first; reveal advanced options only when relevant.
- Put the most important information first and the final action at the end.
- Never ask the user to remember information between screens; prefill what
  they already provided.

## Layout and hierarchy
- Group related labels, controls, and information together; use spacing,
  not borders, to show relationships.
- One dominant call to action per section; secondary actions stay quiet.
- Similar elements look and behave the same. Never give different actions
  the same visual treatment. Reuse components before creating new ones.
- Use familiar patterns: navigation, search, settings, and account where
  users expect them. Do not invent a pattern without a meaningful advantage.
- Remove decoration and visual noise. The hierarchy must read at a glance.

## Targets and reach
- Minimum touch target 44pt, with spacing between targets. No tiny icon as
  the only way to act; enlarge the hit area around important controls.
- Place actions beside the content they affect; form submission near the
  final input.
- On mobile, primary actions sit in the bottom third (one-thumb reach).

## Feedback and motion
- Acknowledge every action within ~400ms. Show loading/success states when
  results are not instant; optimistic updates when safe.
- Animate state changes (added, checked off, reordered), not decoration.
  List interactions must feel instant; ~300ms spring is the ceiling, not
  the target.
- Respect reduced-motion. Every screen needs empty, loading, and error
  states — design all three, not just the happy path.

## Accessibility floor
- Contrast: 4.5:1 body text, 3:1 large text and UI components.
- Every interactive element has a screen-reader label; state (selected,
  disabled, expanded) is announced, not only colored.
- Never encode meaning in color alone.

## Errors
- Accept reasonable input variations; explain requirements before submission.
- Disable impossible actions instead of erroring after the tap.
- Destructive actions get undo, not confirmation dialogs.
- After an error: preserve the user's work, say what went wrong in plain
  language, say exactly how to fix it, offer retry/restore/cancel.

## Flow completion
- Minimize steps; remove unnecessary confirmations and screens. Shortcuts
  for frequent actions.
- Show progress in multi-step flows; save progress; make resuming easy.
- End every flow with a clear completion state: what was accomplished and
  what happens next. Never end on an empty or ambiguous screen.

## Checklist for every interface
1. Identify the user's primary goal.
2. Design the shortest clear path to it.
3. Make the next action visually obvious.
4. Remove anything that distracts from task completion.
5. Immediate feedback after every interaction.
6. Prevent errors before they occur.
7. Preserve user work when something goes wrong.
8. Confirm clearly when the goal is complete.
