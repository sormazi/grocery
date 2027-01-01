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
