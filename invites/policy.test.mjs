import test from 'node:test'
import assert from 'node:assert/strict'
import { policyPage } from './policy.mjs'

const policy = {POLICY_OPERATOR:'Example <Name>', POLICY_EMAIL:'privacy@example.com', POLICY_DATE:'January 1, 2027'}

test('the policy carries the approved meal draft and guest name texts', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.ok(html)
  assert.ok(html.includes("When you ask the app to draft a shopping list for a meal, we send what you typed for the meal and the number of people to Google's Gemini service. Google may use it to improve its products, and human reviewers may read it."))
  assert.ok(html.includes("If you open a list from a link and give a name, the people on that list see it next to what you add or take. We keep it with the list until the list is deleted. You can skip it."))
  assert.equal((html.match(/meals you ask us to draft a list for/g) ?? []).length, 2)
  assert.ok(html.includes('Effective January 1, 2027'))
})

test('typing is visible to members with the list open, not the words', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.ok(html.includes('While you write in a shared list, members who have it open can see that you are typing, but not what.'))
  assert.ok(html.includes('This is off when you switch off “Show seen”; the signal goes through our server and is not saved.'))
})

test('messages and reactions say how long they are kept and who can read them', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.ok(html.includes('Messages and reactions stay in the shared list’s history until the list is deleted, even after a message is edited or deleted.'))
  assert.ok(html.includes('Deleting a message hides it from the list but leaves it in the history.'))
  assert.ok(html.includes('Members of the list can see messages and reactions, including ones sent before they joined, and the people who run Wingding can read them.'))
})

test('dinner reminders are worked out on the phone', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.ok(html.includes('If a shared list has a plan for a meal, your phone can remind you about it, including the evening before and on the day.'))
  assert.ok(html.includes("The reminder is worked out on your phone from the list, uses the list's notification setting, and we do not receive anything extra for it."))
})

test('settings say your phone, not Android settings', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.equal((html.match(/your phone's settings/g) ?? []).length, 2)
  assert.ok(!html.includes('Android settings'))
})

test('the flags.json request says what it contains and what the server sees', () => {
  const html = policyPage('/grocery/privacy', policy)
  assert.ok(html.includes('The app also asks our server for flags.json, a small file of feature switches, when it starts, unless it already fetched it in the last hour.'))
  assert.ok(html.includes('That request does not include your account, your lists or your install number; our server sees your IP address and basic device information, as it does for other connections.'))
})
