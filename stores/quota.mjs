// Google's free months run on Pacific time.
const month = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Los_Angeles', year: 'numeric', month: '2-digit' });

// One SQLite Durable Object counts for every Worker region.
export class StoreQuota {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.sql = ctx.storage.sql;
    this.sql.exec('CREATE TABLE IF NOT EXISTS used(id TEXT PRIMARY KEY, period TEXT, count INTEGER)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS seen(id TEXT PRIMARY KEY, last INTEGER)');
  }

  async fetch(request) {
    const { id, time, op } = await request.json();
    return new Response(null, { status: this.ctx.storage.transactionSync(() => this.reserve(id, time, op, Date.now())) });
  }

  // Counts the request before it is made and never gives it back, so failures cannot pass the cap.
  reserve(id, time, op, now) {
    if (Math.abs(now - time) > 60000) return 401;
    if ((this.env.REVOKED || '').split(',').map(x => x.trim()).includes(id)) return 403;
    const seen = this.sql.exec('SELECT last FROM seen WHERE id=?', id).toArray()[0];
    if (seen && time <= seen.last) return 409;
    const day = new Date(now).toISOString().slice(0, 10);
    const limits = [[op, month.format(now), Number(this.env.MONTHLY_LIMIT)],
      [op + ':' + id, day, Number(this.env.DEVICE_DAILY_LIMIT)]];
    if (!seen) limits.push(['joins', day, Number(this.env.DAILY_JOINS)]);
    const counts = limits.map(([key, period]) => {
      const row = this.sql.exec('SELECT * FROM used WHERE id=?', key).toArray()[0];
      return row?.period === period ? row.count : 0;
    });
    if (limits.some(([, , limit], i) => !Number.isSafeInteger(limit) || counts[i] >= limit)) return 429;
    limits.forEach(([key, period], i) => this.sql.exec('INSERT OR REPLACE INTO used VALUES(?,?,?)', key, period, counts[i] + 1));
    this.sql.exec('INSERT OR REPLACE INTO seen VALUES(?,?)', id, time);
    return 204;
  }
}
