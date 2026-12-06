// 설명서에 적힌 '가져오기 코드'를 꺼내 가짜 Scriptable에서 돌려 보는 시험.
// 쓰는 법: node test\import-test.js <설명서.md> [<설명서2.md> ...]
// 진짜 받아쓰기.js는 설명서와 같은 폴더에 있는 것을 씁니다.
const fs = require("fs");
const path = require("path");
const assert = require("assert");

function extract(mdPath) {
  const md = fs.readFileSync(mdPath, "utf8").replace(/\r\n/g, "\n");
  const m = md.match(/<!-- 가져오기 코드 시작 -->\n```js\n([\s\S]*?)```/);
  if (!m) throw new Error("가져오기 코드를 찾지 못함: " + mdPath);
  return m[1];
}

const ICLOUD = "/private/var/mobile/Library/Mobile Documents/iCloud~dk~simonbs~Scriptable/Documents";
const LOCAL = "/var/mobile/Containers/Data/Application/ABC/Documents";
const TMP = "/private/var/mobile/Containers/Data/Application/ABC/tmp";
const NOT_REAL = /진짜 받아쓰기\.js가 아니에요/;

function makeEnv({ icloudOn, scriptPath, picked, files }) {
  const writes = [];
  let icloudCalls = 0;
  let pickerCalls = 0;
  const fmFor = (kind) => ({
    kind,
    joinPath: (a, b) => a.replace(/\/$/, "") + "/" + b,
    documentsDirectory: () => (kind === "icloud" ? ICLOUD : LOCAL),
    isFileStoredIniCloud: (p) => p.startsWith(ICLOUD),
    // 읽을 수 없으면 null을 돌려준다고 보고 시험한다.
    readString: (p) => (p in files ? files[p] : null),
    writeString: (p, s) => { writes.push({ kind, path: p, text: s }); files[p] = s; },
  });
  const FileManager = {
    local: () => fmFor("local"),
    iCloud: () => {
      icloudCalls++;
      if (!icloudOn) throw new Error("iCloud가 꺼져 있음");
      return fmFor("icloud");
    },
  };
  const alerts = [];
  class Alert {
    constructor() { this.actions = []; }
    addAction(t) { this.actions.push(t); }
    async presentAlert() { alerts.push({ title: this.title, message: this.message, actions: this.actions }); return 0; }
  }
  const DocumentPicker = { openFile: async () => { pickerCalls++; return picked; } };
  const module = { filename: scriptPath };
  return {
    FileManager, Alert, DocumentPicker, module, writes, alerts,
    icloudCalls: () => icloudCalls, pickerCalls: () => pickerCalls,
  };
}

async function run(code, env) {
  const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
  const fn = new AsyncFunction("FileManager", "Alert", "DocumentPicker", "module", code);
  await fn(env.FileManager, env.Alert, env.DocumentPicker, env.module);
}

function cases(code, REAL) {
  const list = [];
  const add = (name, fn) => list.push({ name, fn });

  add("길이로 가를 수 있음(가져오기 코드도 voice-bubble 글자를 품고 있음)", async () => {
    assert.ok(REAL.length >= 20000, "진짜 받아쓰기.js가 너무 짧아짐: " + REAL.length + "자");
    assert.ok(REAL.includes("voice-bubble"), "진짜 받아쓰기.js에 voice-bubble 글자가 없음");
    assert.ok(code.length < 2000, "가져오기 코드가 너무 길어짐: " + code.length + "자");
    assert.ok(code.includes("voice-bubble"));
  });
  add("설명서의 '41KB쯤'이 맞음(아이폰에 보내는 LF 판 기준)", async () => {
    const kb = Math.round(Buffer.byteLength(REAL.replace(/\r\n/g, "\n")) / 1000);
    assert.strictEqual(kb, 41, "받아쓰기.js 크기가 " + kb + "KB로 바뀜. 설명서의 '41KB쯤'을 고칠 것");
  });
  add("iCloud 꺼짐: 앱 안 문서 폴더에 넣고 iCloud는 부르지 않음", async () => {
    const picked = TMP + "/받아쓰기.js";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: { [picked]: REAL } });
    await run(code, env);
    assert.deepStrictEqual(env.writes, [{ kind: "local", path: LOCAL + "/받아쓰기.js", text: REAL }]);
    assert.strictEqual(env.icloudCalls(), 0);
    assert.strictEqual(env.pickerCalls(), 1);
    assert.strictEqual(env.alerts.length, 1);
    assert.strictEqual(env.alerts[0].title, "받아쓰기를 넣었어요");
    assert.match(env.alerts[0].message, /'가져오기'라고/);
  });
  add("iCloud 켜짐: 가져오기 코드가 폴더 안에 있어도 Scriptable 맨 위에 넣음", async () => {
    const picked = TMP + "/받아쓰기.js";
    const env = makeEnv({ icloudOn: true, scriptPath: ICLOUD + "/내 폴더/Untitled Script.js", picked, files: { [picked]: REAL } });
    await run(code, env);
    assert.deepStrictEqual(env.writes, [{ kind: "icloud", path: ICLOUD + "/받아쓰기.js", text: REAL }]);
  });
  add("zip을 고르면 넣지 않음", async () => {
    const picked = TMP + "/받아쓰기.zip";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: { [picked]: "PK\u0003\u0004" } });
    await assert.rejects(run(code, env), /zip을 골랐다면/);
    assert.strictEqual(env.writes.length, 0);
  });
  add("다른 스크립트(.js)를 고르면 넣지 않음", async () => {
    const picked = LOCAL + "/Daily Water Tracker.js";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: { [picked]: "// water\n" } });
    await assert.rejects(run(code, env), NOT_REAL);
    assert.strictEqual(env.writes.length, 0);
  });
  add("확장자가 대문자(.JS)여도 되고, 있던 받아쓰기.js는 새 것으로 덮음", async () => {
    const picked = TMP + "/받아쓰기.JS";
    const files = { [picked]: REAL + "// 새 판\n", [LOCAL + "/받아쓰기.js"]: REAL };
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/가져오기.js", picked, files });
    await run(code, env);
    assert.strictEqual(env.writes[0].text, REAL + "// 새 판\n");
  });
  // 2026-12-06 아이폰에서 받아쓰기 안에 가져오기 코드가 들어갔던 일을 막는 시험들.
  for (const name of ["Untitled Script.js", "받아쓰기.js"]) {
    add("가져오기 코드가 든 파일(" + name + ")을 고르면 넣지 않음", async () => {
      const picked = ICLOUD + "/" + name;
      const env = makeEnv({ icloudOn: true, scriptPath: ICLOUD + "/가져오기.js", picked, files: { [picked]: code } });
      await assert.rejects(run(code, env), NOT_REAL);
      assert.strictEqual(env.writes.length, 0);
    });
  }
  // 아이폰은 한글 파일 이름을 풀어 쓴 꼴(NFD)로 줄 수도 있어서 둘 다 본다.
  for (const [label, name] of [["보통 꼴", "받아쓰기.js"], ["풀어 쓴 꼴", "받아쓰기.js".normalize("NFD")]]) {
    add("가져오기 스크립트 이름이 '받아쓰기'(" + label + ")이면 고르기 전에 멈춤", async () => {
      const picked = TMP + "/받아쓰기.js";
      const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/" + name, picked, files: { [picked]: REAL } });
      await assert.rejects(run(code, env), /이름이 '받아쓰기'라서 멈췄어요/);
      assert.strictEqual(env.pickerCalls(), 0);
      assert.strictEqual(env.writes.length, 0);
    });
  }
  add("짧은데 voice-bubble 글자만 있는 파일은 넣지 않음", async () => {
    const picked = TMP + "/받아쓰기.js";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: { [picked]: "// voice-bubble\n" } });
    await assert.rejects(run(code, env), NOT_REAL);
    assert.strictEqual(env.writes.length, 0);
  });
  add("파일을 읽지 못하면(null) 엉뚱한 오류 대신 같은 안내를 냄", async () => {
    const picked = TMP + "/받아쓰기.js";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: {} });
    await assert.rejects(run(code, env), NOT_REAL);
    assert.strictEqual(env.writes.length, 0);
  });
  add("zip을 두 번 풀어 생긴 '받아쓰기 2.js'도 진짜면 받아쓰기.js로 넣음", async () => {
    const picked = TMP + "/받아쓰기 2.js";
    const env = makeEnv({ icloudOn: false, scriptPath: LOCAL + "/Untitled Script.js", picked, files: { [picked]: REAL } });
    await run(code, env);
    assert.deepStrictEqual(env.writes, [{ kind: "local", path: LOCAL + "/받아쓰기.js", text: REAL }]);
  });
  return list;
}

async function check(mdPath) {
  const code = extract(mdPath);
  const REAL = fs.readFileSync(path.join(path.dirname(mdPath), "받아쓰기.js"), "utf8");
  let pass = 0;
  const fails = [];
  for (const c of cases(code, REAL)) {
    try { await c.fn(); pass++; } catch (e) { fails.push(c.name + " → " + e.message.split("\n")[0]); }
  }
  return { code, pass, fails };
}

(async () => {
  const codes = [];
  let failed = false;
  for (const p of process.argv.slice(2)) {
    const r = await check(p);
    console.log("통과 " + r.pass + "개, 실패 " + r.fails.length + "개: " + p);
    for (const f of r.fails) console.log("  실패: " + f);
    if (r.fails.length) failed = true;
    codes.push(r.code);
  }
  if (codes.length > 1) {
    if (codes.every((c) => c === codes[0])) console.log("두 설명서의 가져오기 코드가 같음");
    else { console.log("실패: 설명서 두 곳의 가져오기 코드가 다름"); failed = true; }
  }
  if (failed) process.exit(1);
})().catch((e) => { console.error("실패: " + e.message); process.exit(1); });
