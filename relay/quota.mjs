// One SQLite Durable Object serializes reservations across Worker regions.
export class VoiceQuota {
  constructor(ctx, env) {
    this.env = env;
    this.ctx = ctx;
    this.sql = ctx.storage.sql;
    this.sql.exec('CREATE TABLE IF NOT EXISTS usage(id TEXT PRIMARY KEY, day INTEGER, count INTEGER, minute INTEGER, burst INTEGER, last INTEGER)');
  }

  async fetch(request) {
    const { id, time, automatic } = await request.json();
    const isDraft = new URL(request.url).pathname.includes('draft');
    const status = this.ctx.storage.transactionSync(() => isDraft
      ? this.reserveDraft(id, time, automatic, Date.now())
      : this.reserve(id, time, automatic, Date.now()));
    return new Response(null, { status });
  }

  reserve(id, time, automatic, now) {
    if (Math.abs(now - time) > 60000) return 401;
    if ((this.env.REVOKED || '').split(',').map(x => x.trim()).includes(id)) return 403;
    const day = Math.floor(now / 86400000), minute = Math.floor(now / 60000);
    const read = key => this.sql.exec('SELECT * FROM usage WHERE id=?',key).toArray()[0];
    const device = read(id), global = read('global');
    if (device && time <= device.last) return 409;
    const count = row => row?.day === day ? row.count : 0;
    const burst = device?.minute === minute ? device.burst : 0;
    // Reserve one cent per 20s request, including failed calls. Never refund on missing usage.
    const budget = Number(this.env.DAILY_CENTS);
    if (!Number.isSafeInteger(budget) || budget <= count(global) || burst >= 5 || count(device) >= 40) return 429;
    const write = (key,n,b) => this.sql.exec('INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?,?)',key,day,n,minute,b,time);
    if (automatic && !device) {
      const joins = count(read('joins'));
      if (joins >= 20) return 429;
      write('joins',joins+1,0);
    }
    write('global',count(global)+1,0);
    write(id,count(device)+1,burst+1);
    if (!device) console.log({event:'voice_enrolled',id});
    return 204;
  }

  reserveDraft(id, time, automatic, now) {
    if (Math.abs(now - time) > 60000) return 401;
    if ((this.env.REVOKED || '').split(',').map(x => x.trim()).includes(id)) return 403;
    const day = Math.floor(now / 86400000), minute = Math.floor(now / 60000);
    const read = key => this.sql.exec('SELECT * FROM usage WHERE id=?',key).toArray()[0];
    const device = read(id), global = read('global');
    if (device && time <= device.last) return 409;
    const count = row => row?.day === day ? row.count : 0;
    const burst = device?.minute === minute ? device.burst : 0;
    // Invalid or missing DAILY_DRAFTS refuses every draft.
    const budget = Number(this.env.DAILY_DRAFTS);
    if (!Number.isSafeInteger(budget) || budget <= count(global) || burst >= 5 || count(device) >= 10) return 429;
    const write = (key,n,b) => this.sql.exec('INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?,?)',key,day,n,minute,b,time);
    if (automatic && !device) {
      const joins = count(read('joins'));
      if (joins >= 20) return 429;
      write('joins',joins+1,0);
    }
    write('global',count(global)+1,0);
    write(id,count(device)+1,burst+1);
    return 204;
  }
}
