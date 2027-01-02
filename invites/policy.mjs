import { shell } from './page.mjs'

// The privacy policy and the account deletion page. They stay unpublished (404) until all three Worker variables are set,
// so the operator's name and address are never in this public repository. See PRIVACY.md before changing or publishing them.
const needed = ['POLICY_OPERATOR', 'POLICY_EMAIL', 'POLICY_DATE']
const escape = text => text.replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`)

const css = `<style>
main{padding-bottom:max(40px,env(safe-area-inset-bottom))}
h2{text-transform:lowercase;font:14px/1.6 pixel,ui-monospace,monospace;margin:36px 0 10px}
p+p,ul+p,ol+p,.go+p,p+ul,dl+p,p+dl{margin-top:12px}
main ul,main ol{list-style:disc;margin:12px 0 0;padding-left:22px}main ol{list-style:decimal}
li+li{border:0;margin-top:8px}dl{margin:0}dt{margin-top:16px}dd{margin:2px 0 0;color:#b0b0b0}
a{color:#fff;overflow-wrap:anywhere}nav a{display:flex;align-items:center;min-height:48px}
nav{margin-top:12px}main .go{color:#000;margin-top:16px}
</style>`
const page = (title, body) => shell(`${title} · wingding`, `<body><main>${css}<h1>${title}</h1>${body}</main></body>`,
  {title:`${title} · wingding`, description:'wingding, a shopping list app for android.'})
const list = items => `<ul>${items.map(i => `<li>${i}</li>`).join('')}</ul>`
const pairs = rows => `<dl>${rows.map(([name, text]) => `<dt>${name}</dt><dd>${text}</dd>`).join('')}</dl>`

function privacy(who, email, date) {
  const mail = `<a href="mailto:${email}">${email}</a>`
  return page('privacy policy', `
<p class="quiet">Effective ${date}</p>
<p>Wingding is a shopping list app for Android. It was called Grocery before. It is run by ${who} (“we”). This policy explains what the app stores, what leaves your phone, who receives it and how to delete it.</p>
<nav><a href="/grocery/delete-account">&gt; delete your account</a></nav>
<h2>In short</h2>${list([
  'You can use your personal list without an account, and it then stays on your phone.',
  'Daily online backup is preselected when you sign in. It saves all your lists to our server, and you can switch it off.',
  'Shared lists are stored on our server so that members can sync. We can read them. Anyone with an invite link can see the list.',
  'The app has no ads and no advertising trackers.',
  'We never sell your data, not even as totals.'])}
<h2>What stays on your phone</h2>
<p>Your personal list, home items and purchase history are stored on your phone, along with your saved stores, reminders and settings. We do not receive them unless you use one of the features below.</p>
<p>If you export a backup file, the app creates a file locked with your recovery phrase. It holds your personal list, home items, history, saved stores and a copy of your shared lists. You choose where to keep it. We never receive the file or the phrase, so we cannot recover either one.</p>
<p>If you copy your personal list into a shared list, the copy is treated as shared list data.</p>
<h2>Accounts and shared lists</h2>
<p>You need an account only for shared lists and online backup. For your account and shared lists, we store:</p>${list([
  'your email address, which we use to sign you in',
  'the name you choose to show on an invite, if you give one',
  'a name a guest gives on an invite link, if they give one',
  'the names and members of your shared lists',
  'list items, home inventory and confirmed purchases, including who made each change and when',
  'the history of those changes, including items that were later removed',
  'messages and reactions on a shared list, including edits and messages that were later deleted',
  'the newest change you have seen on each shared list, unless you switch off “show seen” for that list'])}
<p>You can sign in with a code we send by email. On some phones you can use a Gmail address instead: Android shows a sheet from Google, and if you agree, Google confirms the address to us. We receive the address, whether Google confirmed it and, for a work or school account, its organization’s domain. We do not receive your password or anything else from your Google account.</p>
<p>Other members can see all of this list data. They also see the part of your email address before the @, whether you have the list open and when you last changed it. Someone who joins later can see earlier activity.</p>
<p>“Show seen” is on for each shared list until you switch it off in the list’s settings. While it is on, other members can see which items you have seen, but not when. If you switch it off, we erase how far you had seen the list and keep only that choice. Other members’ apps are told that you do not share this, and you cannot see what they have seen.</p>
<p>While you write in a shared list, members who have it open can see that you are typing, but not what. This is off when you switch off “Show seen”; the signal goes through our server and is not saved.</p>
<p>The owner of a list can invite people with a link. Anyone who has the link can open the list in a web browser without an account. They can see its name and items, check items off, add items and remove items that were added from a browser. These changes are stored without a name unless a guest gives one. If you open a list from a link and give a name, the people on that list see it next to what you add or take. We keep it with the list until the list is deleted. You can skip it. The name stays in your browser for that link only, without a cookie, and is not used across links. Removing an item does not remove earlier changes or a name from the list’s history until the list is deleted. Anyone with the link can also join in the app, up to 50 members, and then sees everything other members see.</p>
<p>Messages and reactions stay in the shared list’s history until the list is deleted, even after a message is edited or deleted. Deleting a message hides it from the list but leaves it in the history. Members of the list can see messages and reactions, including ones sent before they joined, and the people who run Wingding can read them.</p>
<p>The invite can say who it is from. The app asks the owner for a name, which can be any name, and the owner can leave it out. Everyone with the link can see that name, the list’s name, and how many members and unchecked items the list has. The message preview shows the owner’s chosen name and the list’s name, so chat and email apps that the link is sent through receive them too. If the owner leaves their name out, the preview still shows the list’s name. Turning the link off does not remove previews from messages already sent.</p>
<p>The link works until the owner turns it off, removes a member or deletes the list, so share it only with people you trust. Links made by older versions of the app work for 24 hours, or until someone joins or a new link is made, and cannot be used to add items in a browser.</p>
<p>The people who run Wingding can read shared list data. We use it to run and fix the service.</p>
<h2>Online backup</h2>
<p>Daily backup is preselected when you sign in. You can switch it off before you sign in, or later in settings. If you were already signed in before we added it, it stays off until you turn it on. Restoring a backup also turns it on, unless you switch that off first.</p>
<p>While it is on, the app saves these to our server with your account:</p>${list([
  'your personal list, home items and history',
  'your saved stores and their locations',
  'a copy of every shared list you are in: its name, items, home items and purchases, including what other members added, but not who the members are'])}
<p>It does not include voice recordings, reminders or settings. The app saves once a day, even when it is closed, and after you leave it if something changed. The daily backup stops if you do not open the app for 7 days.</p>
<p>You can add a recovery phrase. Your phone then encrypts each new copy before sending it, and we cannot read it or recover a lost phrase. Without a phrase, copies are not encrypted this way, and the people who run Wingding can read them. We use backups only to restore your data.</p>
<p>We keep up to three daily copies for each of the last three phones or installs that saved one. Turning backup off or signing out stops new copies but keeps the saved ones. Choose “delete backups” in settings to delete them all. If you erase your history or change your phrase, the older copies are deleted the next time a backup is saved.</p>
<p>If you leave a shared list or it is deleted, copies of it stay in older backups, yours and other members’, until newer copies replace them or the person deletes them.</p>
<h2>Notifications</h2>
<p>Store reminders are created on your phone. If you allow notifications and use a shared list, we also notify you when another member changes it. For this we store an address for your phone, provided by Google’s Firebase Cloud Messaging, with your account.</p>
<p>Each notification passes through Google. It contains the list name, the item names or the message, and the part of the other member’s email address before the @. You can turn these notifications off for each list or in your phone's settings. Signing out tells our server to stop sending them to that phone.</p>
<p>If a shared list has a plan for a meal, your phone can remind you about it, including the evening before and on the day. The reminder is worked out on your phone from the list, uses the list's notification setting, and we do not receive anything extra for it.</p>
<h2>Voice</h2>
<p>The app records only while you use the mic button. The recording goes to our server on Cloudflare, which passes it to Google’s Gemini service to pick out the items. Our server does not save the recording or the items. It keeps an ID for your phone’s copy of the app and a count of requests to prevent abuse, and it logs technical details such as usage and errors.</p>
<p>Google may use the recording to improve its products, and its human reviewers may process it. Please do not say anything personal or sensitive when you use the mic button.</p>
<p>If our voice service is unavailable, or you do not allow the microphone, the app opens your phone’s own dictation service. That service has its own privacy policy, and we do not receive the recording.</p>
<h2>Meal drafts</h2>
<p>When you ask the app to draft a shopping list for a meal, we send what you typed for the meal and the number of people to Google's Gemini service. Google may use it to improve its products, and human reviewers may read it.</p>
<p>The chat, names, the date and the list are never sent. Our server does not keep the meal or the drafted items. It keeps an ID for your phone’s copy of the app and a count of requests to prevent abuse, and it logs technical details such as status, duration, token counts and cost.</p>
<h2>Location and stores</h2>
<p>Location is optional. The app asks for it when you first open it, and the rest of the app works if you say no. It is used in these ways:</p>${pairs([
  ['Store reminders', 'Your phone checks whether you have arrived at a store you saved, even when the app is closed. Google Play services on your phone does this. We do not receive your location for this.'],
  ['Finding a store', 'When you tap to find stores, the app sends a location to Photon, a map search service run by komoot. The location is your own or the area you typed, rounded to about 100 meters. Your items are not sent.'],
  ['Looking up an address', 'When you type an address, city or ZIP code, the app sends it to your phone’s address lookup service, usually provided by Google.'],
  ['Noticing stores automatically', 'This is off unless you turn it on. Wingding then collects your location in the background, even when the app is closed or not in use. It sends your location, rounded to about 100 meters, and the kinds of store you need to our server on Cloudflare. Your items are not sent. Our server does not save or log the location. It keeps an ID for your phone’s copy of the app and a count of requests to prevent abuse.']])}
<p>You can turn off automatic store detection in the app, or remove location access in your phone's settings, at any time.</p>
<h2>Who receives information</h2>${pairs([
  ['Members of your shared lists', 'Shared list data and the start of your email address, to share the list.'],
  ['Supabase', 'Account, shared list and online backup data. It runs our databases and sign-in.'],
  ['Google', 'Your email address and sign-in codes, notifications, voice recordings, typed addresses and meals you ask us to draft a list for. It delivers sign-in emails and notifications, confirms Gmail addresses when you choose that, picks out spoken items and looks up addresses.'],
  ['Cloudflare', 'Voice recordings, meals you ask us to draft a list for, rounded location for automatic store detection, and visits to our web pages, including lists opened from an invite link. It runs our servers.'],
  ['komoot (Photon)', 'Rounded location or area when you look for a store, to find stores.']])}
<p>Like any internet service, these companies also receive your IP address and basic device information when the app connects to them. Their own privacy policies apply to how they handle it.</p>
<p>The app also asks our server for flags.json, a small file of feature switches, when it starts, unless it already fetched it in the last hour. That request does not include your account, your lists or your install number; our server sees your IP address and basic device information, as it does for other connections.</p>
<p>We may also disclose information if the law requires it. If Wingding changes hands, your information may move to the new owner under this policy, and we will tell you first.</p>
<h2>How long we keep information</h2>${pairs([
  ['Account', 'Until you delete it.'],
  ['Shared lists and their history', 'Until the list is deleted. Copies can stay longer in members’ online backups.'],
  ['How far you have seen a shared list', 'Until you switch off “show seen” or leave the list, or the list or your account is deleted.'],
  ['Invite links and the name on them', 'Until the owner turns them off, removes a member or deletes the list. Links from older app versions end after 24 hours.'],
  ['Online backups', 'Until you delete them or your account, or newer copies replace them.'],
  ['Notification address', 'Until you sign out, delete your account, or a notification fails because the app was uninstalled.'],
  ['App ID and request counts for voice, meal drafts and store lookups', 'No set limit.'],
  ['Server logs on Cloudflare', 'About 7 days.'],
  ['Sign-in and database logs on Supabase', 'For as long as Supabase keeps them.']])}
<h2>Deleting your information</h2>
<p>You can delete your account in the app or by email. <a href="/grocery/delete-account">See how, and what is deleted</a>. To remove what is on your phone, erase your history in the app or uninstall it.</p>
<p>You can also email ${mail} to ask for a copy of your information or to correct it.</p>
<h2>Security</h2>
<p>Information is encrypted while it travels between the app and our servers. Access to our databases is limited to the people who run Wingding. No system is perfectly secure.</p>
<h2>Children</h2>
<p>Wingding is meant for people aged 18 and over. We do not knowingly collect information from younger people. If you think we have, email us and we will delete it.</p>
<h2>Tracking</h2>
<p>The app does not track you across other companies’ apps or websites, so it does not respond to “do not track” signals.</p>
<h2>Changes to this policy</h2>
<p>We will post changes here and update the date at the top. If a change affects how we use information we already have, we will tell you in the app and ask for your agreement first.</p>
<h2>Contact</h2>
<p>${who}<br>${mail}</p>`)
}

const deletion = (who, email) => page('delete your account', `
<p>This page is for Wingding, a shopping list app for Android run by ${who}. Deleting your account can't be undone.</p>
<h2>By email</h2>
<p>You don't need the app. Write from the address you sign in with, so we know the account is yours. We delete it within 30 days and reply when it's done.</p>
<a class="go" href="mailto:${email}?subject=${encodeURIComponent('Delete my Wingding account')}&amp;body=${encodeURIComponent('Please delete the Wingding account for this email address.')}">email a deletion request</a>
<p class="quiet">or write to ${email}</p>
<h2>In the app</h2>
<ol><li>Open settings, then account.</li><li>Tap “delete account”, then “delete”.</li></ol>
<p>If other people are on a list you own, remove them first. The account is deleted right away.</p>
<h2>What is deleted</h2>${list([
  'your account and email address',
  'the lists you own, with their items, home inventory and history',
  'your online backups, including their copies of shared lists',
  'the address used to send notifications to your phone'])}
<h2>What is kept</h2>${list([
  'Changes you made on other people’s lists stay on those lists, marked with a random ID instead of your name or email.',
  'If you shared a list, copies of it can stay in other members’ online backups until newer copies replace them or they delete them.',
  'An ID for the app on your phone and a count of its requests, used to prevent abuse. It is not linked to your account.',
  'Server logs stay until they expire: about 7 days on Cloudflare, and for as long as Supabase keeps them.',
  'Your personal list stays on your phone until you uninstall the app.'])}
<nav><a href="/grocery/privacy">&gt; privacy policy</a></nav>`)

/** The page at this path, or undefined when there is none or it is not ready to publish. */
export function policyPage(path, env) {
  const make = {'/grocery/privacy':privacy, '/grocery/delete-account':deletion}[path]
  if (make && needed.every(name => env[name]?.trim())) return make(...needed.map(name => escape(env[name].trim())))
}
