// Node.js 18+，仅使用内置模块，目标固定为本机回环地址。
// 示例：node tools/race.mjs --confirm --port 18270
import { randomBytes } from 'node:crypto';

const help = '用法  node tools/race.mjs --confirm [--port 18270]';
console.log('本测试将注册 8 个随机测试账号并写入预约历史。结束时会自动取消测试预约、释放座位，账号和历史仍保留在数据库中。');
const args = process.argv.slice(2);
if (args.includes('--help') || args.includes('-h')) {
  console.log(help);
  process.exit(0);
}
if (!args.includes('--confirm')) {
  console.error('尚未写入数据。确认使用测试库后，请加入 --confirm。');
  console.error(help);
  process.exit(2);
}
const portArg = args.filter(x => x !== '--confirm').join(' ');
const match = /^(?:--port[= ])?(\d{1,5})$/.exec(portArg || '18270');
if (!match || +match[1] < 1 || +match[1] > 65535) {
  console.error('端口必须是 1 至 65535 的整数。' + help);
  process.exit(2);
}

const base = 'http://127.0.0.1:' + Number(match[1]);
const prefix = 'race_' + randomBytes(6).toString('hex') + '_';
const accounts = [];
let date, slot;

function check(condition, message) {
  if (!condition) throw new Error(message);
}

// Node 不会像浏览器那样保存 Cookie。给每个测试用户单独传入会话。
async function api(path, who, method = 'GET', body, expected = 200) {
  const headers = {};
  if (who) headers.Cookie = who.cookie;
  if (body) headers['Content-Type'] = 'application/json';
  const response = await fetch(base + '/api/' + path, {
    method, headers, body: JSON.stringify(body), redirect: 'error',
    signal: AbortSignal.timeout(20000)
  });
  const text = await response.text();
  const data = text ? JSON.parse(text) : null;
  const status = response.status;
  check([expected].flat().includes(status),
    method + ' /api/' + path + ' 收到 HTTP ' + status + '，预期 ' + expected + '。' + (data?.message || ''));
  return { status, data, cookie: response.headers.get('set-cookie')?.split(';')[0] };
}

async function register(i) {
  const username = prefix + i;
  const { data, cookie } = await api('auth/register', null, 'POST', {
    username, nickname: '并发测试' + i, password: randomBytes(20).toString('hex')
  }, 201);
  check(data.username === username && /^STUDYSEAT[0-9]*=/.test(cookie), '注册后未获得对应用户会话');
  accounts.push({ username, cookie, expected: [] });
}

const seats = async who => (await api('seats?date=' + date + '&slot=' + slot, who)).data;
const history = async who => (await api('bookings', who)).data;
const reserve = (who, seat) => api('bookings', who, 'POST', { seatId: seat.id, date, slot }, [201, 409]);
const cancel = (who, id, expected = 204) => api('bookings/' + id, who, 'DELETE', undefined, expected);

// 比较每个账号的全部历史，失败请求不得残留预约记录。
async function checkHistory() {
  for (const who of accounts) {
    const actual = await history(who);
    const correct = actual.length === who.expected.length && who.expected.every(e =>
      actual.some(b => b.id === e.id && b.status === e.status && b.seatId === e.seatId &&
        b.date === date && b.slot === slot));
    check(correct, who.username + ' 的历史记录和成功请求不一致，可能存在未回滚的预约');
  }
}

async function recordWinner({ who, seat }, result) {
  check(result.status === 201 && Number.isSafeInteger(result.data?.id) &&
    result.data.seatId === seat.id && result.data.status === 'ACTIVE', '预约成功响应内容异常');
  const entry = { id: result.data.id, seatId: seat.id, status: 'ACTIVE' };
  who.expected.push(entry);
  await checkHistory();
  const mine = (await seats(who)).filter(s => s.status === 'MINE');
  check(mine.length === 1 && mine[0].id === seat.id, '预约历史与实际占用不一致');
  return { who, seat, entry };
}

async function race(label, attempts) {
  // 一起发起 8 个独立请求。即使某个请求失败，也先等其余请求结束，再清理占用。
  const results = await Promise.allSettled(attempts.map(a => reserve(a.who, a.seat)));
  const error = results.find(r => r.status === 'rejected');
  if (error) throw error.reason;
  const codes = results.map(r => r.value.status);
  const ok = codes.filter(x => x === 201).length;
  const conflict = codes.filter(x => x === 409).length;
  console.log(label + '　HTTP 201 成功 ' + ok + ' 次，HTTP 409 冲突 ' + conflict + ' 次');
  check(ok === 1 && conflict === 7, '并发结果不符合预期，状态码为 ' + codes.join('、'));
  const index = codes.indexOf(201);
  const winner = await recordWinner(attempts[index], results[index].value);
  console.log('  已核对全部账号的预约历史及获胜者的座位占用，未发现多余预约。');
  return winner;
}

async function release({ who, seat, entry }) {
  await cancel(who, entry.id);
  entry.status = 'CANCELLED';
  await checkHistory();
  check((await seats()).some(s => s.id === seat.id && s.status === 'FREE'), seat.code + ' 取消后未恢复空闲');
}

async function run() {
  console.log('正在连接 ' + base + '，本次测试账号前缀为 ' + prefix);
  const { data: config } = await api('config');
  check(/^\d{4}-\d{2}-\d{2}$/.test(config.today) && Array.isArray(config.slots), '服务配置与拾座接口不符');
  // 使用后端的北京时间日期，不依赖本机的时区。
  const tomorrow = new Date(config.today + 'T00:00:00Z');
  tomorrow.setUTCDate(tomorrow.getUTCDate() + 1);
  date = tomorrow.toISOString().slice(0, 10);
  let free;
  for (const period of config.slots) {
    slot = period.id;
    free = (await seats()).filter(s => s.status === 'FREE').slice(0, 8);
    if (free.length === 8) {
      console.log(config.database + '　' + date + ' ' + period.label + '　' + free.map(s => s.code).join('、'));
      break;
    }
  }
  check(free?.length === 8, '明天没有至少 8 个空座的时段，请在空闲测试库中运行');
  for (let i = 1; i <= 8; i++) await register(i);
  await checkHistory();

  const first = await race('第一组 · 8 人争同一座位 ' + free[0].code,
    accounts.map(who => ({ who, seat: free[0] })));
  const other = accounts.find(a => a !== first.who);
  await cancel(other, first.entry.id, 404);
  await checkHistory();
  check((await seats(other)).some(s => s.id === first.seat.id && s.status === 'TAKEN'),
    '越权取消影响了他人的座位');
  await release(first);
  const retry = await recordWinner({ who: other, seat: first.seat }, await reserve(other, first.seat));
  await release(retry);
  console.log('  他人取消返回 404。本人取消后，另一账号成功重订并再次释放。');

  const single = accounts.find(a => !a.expected.length);
  const second = await race('第二组 · 1 人同时争 8 个座位', free.map(seat => ({ who: single, seat })));
  await release(second);
  const after = await seats();
  check(free.every(seat => after.some(s => s.id === seat.id && s.status === 'FREE')),
    '测试结束后部分座位没有恢复空闲，请检查是否有其他用户同时使用该时段');
}

try {
  await run();
} catch (error) {
  process.exitCode = 1;
  console.error('验收失败。' + error.message + (error.cause?.message ? ' ' + error.cause.message : ''));
} finally {
  // 仅处理本次新注册的账号。中途断言失败时也尝试取消已经提交的预约。
  for (const who of accounts) {
    try {
      for (const b of await history(who)) {
        if (b.status === 'ACTIVE') await cancel(who, b.id);
      }
      check(!(await history(who)).some(b => b.status === 'ACTIVE'), '还存在有效预约');
      await api('auth/logout', who, 'POST', undefined, 204);
    } catch (error) {
      process.exitCode = 1;
      console.error('请检查测试账号 ' + who.username + ' 的清理状态。' + error.message);
    }
  }
}
if (!process.exitCode) console.log('验收通过。共保留 8 个测试账号、3 条已取消记录，所有测试座位均已释放。');

