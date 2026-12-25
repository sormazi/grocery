// Only publish the fingerprint of the existing pilot APK. Add the Play signer at release.
const fingerprint = '961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659'
  .toUpperCase().match(/../g).join(':')
const android = [{
  relation: ['delegate_permission/common.handle_all_urls'],
  target: { namespace: 'android_app', package_name: 'app.grocerylist.local',
            sha256_cert_fingerprints: [fingerprint] }
}]
const headers = {
  'Cache-Control': 'no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'",
  'X-Robots-Tag': 'noindex, nofollow'
}
export default {
  fetch(request, env) {
    if (!['GET','HEAD'].includes(request.method)) return new Response(null,{status:405})
    const path = new URL(request.url).pathname
    if (path === '/.well-known/assetlinks.json') return Response.json(android)
    if (path === '/.well-known/apple-app-site-association' && /^[A-Z0-9]{10}$/.test(env.APPLE_TEAM_ID || '')) {
      return Response.json({applinks:{details:[{
        appIDs:[env.APPLE_TEAM_ID+'.app.grocerylist.local'],
        components:[{'/':'/grocery/join/*'}]
      }]}})
    }
    const code = path.match(/^\/grocery\/join\/([a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12})$/i)?.[1]
    if (!code) return new Response('invite unavailable',{status:404,headers})
    // Link previews and browser visits never contact Supabase or redeem the invitation.
    return new Response(`<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>grocery · list invitation</title>
<style>body{background:#000;color:#fff;font:16px/1.6 monospace;max-width:30rem;margin:14vh auto;padding:1.5rem}code{display:block;user-select:all;overflow-wrap:anywhere;border:1px solid #777;padding:1rem}p{color:#ccc}</style>
<h1>grocery</h1><h2>&gt; shared list invite</h2>
<p>copy this code. open grocery, tap [lists], then join with code, and paste it. sign in and confirm to join.</p>
<code>${code}</code><p>only accept invites from people you trust. codes expire after 24 hours or one use.</p></html>`,
      {headers:{...headers,'Content-Type':'text/html; charset=utf-8'}})
  }
}
