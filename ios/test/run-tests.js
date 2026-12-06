// 아이폰용 받아쓰기.js의 규칙 부분을 PC에서 시험한다.
// 실행: node test\run-tests.js   (voice-bubble-ios 폴더에서)
// 안드로이드 GlossaryTest.kt, PromptsTest.kt와 같은 예를 쓰고,
// Groq·Claude 대신 가짜 서버를 붙여 요청 모양과 흐름(Pipeline.kt)을 본다. 진짜 서버에는 연결하지 않는다.
"use strict";

const fs = require("fs");
const path = require("path");
const vm = require("vm");
const assert = require("assert");

const SCRIPT = path.join(__dirname, "..", "받아쓰기.js");
const MARK = "// ===== 여기부터는 아이폰(Scriptable)에서만 쓰는 부분 =====";
const src = fs.readFileSync(SCRIPT, "utf8");
const cut = src.indexOf(MARK);
if (cut < 0) throw new Error("받아쓰기.js에서 표시 줄을 찾지 못했어요: " + MARK);

const ctx = vm.createContext({});
vm.runInContext(
  src.slice(0, cut) +
    "\n;globalThis.X = { Glossary, Prompts, Transcript, runPipeline, readSettings, cleanKey, checkKeys," +
    " friendlyError, ApiError, NetworkError, UserError, LANG_KO, LANG_EN, LANG_AUTO, DEFAULTS };",
  ctx,
  { filename: "받아쓰기.js" }
);
const X = ctx.X;

// 다른 실행 공간에서 만든 배열도 비교할 수 있게 JSON으로 비교한다
function eq(actual, expected, note) {
  assert.strictEqual(JSON.stringify(actual), JSON.stringify(expected), note);
}

const tests = [];
function test(name, fn) {
  tests.push([name, fn]);
}

// ───────────── 단어장 (GlossaryTest.kt와 같은 예) ─────────────

const g = X.Glossary.parse([
  "Claude Code <- 클로드 코드, 클로즈 코드",
  "SK 아이젠 <- skizen, 에스케이 아이젠, 아이젠",
  "교통약자 <- 교통역자",
].join("\n"));

test("단어장: 잘못 들린 말 바꾸기", () => {
  eq(g.apply("클로즈 코드에서 skizen 폴더 열어줘"), "Claude Code에서 SK 아이젠 폴더 열어줘");
  eq(g.apply("교통역자 택시"), "교통약자 택시");
});

test("단어장: 띄어쓰기 무시", () => {
  eq(g.apply("클로드코드 켜 줘"), "Claude Code 켜 줘");
});

test("단어장: 영어 대소문자 무시", () => {
  eq(g.apply("SKIZEN 지원서"), "SK 아이젠 지원서");
});

test("단어장: 바른 표기의 띄어쓰기도 바로잡기", () => {
  eq(g.apply("SK아이젠 지원서"), "SK 아이젠 지원서");
  eq(g.apply("claude code 좋아"), "Claude Code 좋아");
});

test("단어장: 맞게 쓴 글은 그대로", () => {
  eq(g.apply("SK 아이젠에 지원했어"), "SK 아이젠에 지원했어");
  eq(g.apply("Claude Code 좋아"), "Claude Code 좋아");
});

test("단어장: 낱말 앞의 짧은 말", () => {
  eq(g.apply("아이젠 지원"), "SK 아이젠 지원");
});

test("단어장: 긴 말 먼저", () => {
  eq(g.apply("에스케이 아이젠 지원"), "SK 아이젠 지원");
  eq(g.apply("에스케이아이젠 지원"), "SK 아이젠 지원");
});

test("단어장: 낱말 한가운데는 그대로", () => {
  eq(g.apply("다이아이젠"), "다이아이젠");
  eq(g.apply("skizens"), "skizens");
});

test("단어장: 빈 경우", () => {
  eq(X.Glossary.parse("").apply("아무 말"), "아무 말");
  eq(g.apply(""), "");
});

test("단어장 읽기: 메모와 빈 줄 건너뛰기", () => {
  eq(X.Glossary.parse("# 메모\n\n홍길동\n  가압류  \n").writes, ["홍길동", "가압류"]);
});

test("단어장 읽기: ← 와 ， 도 됨", () => {
  const p = X.Glossary.parse("소멸시효 ← 소멸 시요，소멸 시호");
  eq(p.writes, ["소멸시효"]);
  eq(p.terms[0].soundsLike, ["소멸 시요", "소멸 시호"]);
  eq(p.apply("소멸 시요가 지났어요"), "소멸시효가 지났어요");
});

test("단어장 읽기: 같은 표기는 하나로 (대소문자 무시)", () => {
  const p = X.Glossary.parse("Claude Code <- 클로드 코드\nclaude code <- 클로즈 코드, 클로드 코드, Claude Code");
  eq(p.writes, ["Claude Code"]);
  eq(p.terms[0].soundsLike, ["클로드 코드", "클로즈 코드"]);
});

test("단어장 읽기: 빈칸 정리", () => {
  const p = X.Glossary.parse("  SK   아이젠   <-   에스케이   아이젠 ");
  eq(p.writes, ["SK 아이젠"]);
  eq(p.terms[0].soundsLike, ["에스케이 아이젠"]);
});

test("단어장: 정규식 기호는 글자 그대로", () => {
  const p = X.Glossary.parse("C++ <- 씨플플, 씨 플러스 플러스");
  eq(p.apply("씨플플 공부"), "C++ 공부");
  eq(p.apply("씨 플러스 플러스 공부"), "C++ 공부");
  eq(p.apply("C 공부"), "C 공부");
});

test("단어장: 지시문 줄", () => {
  eq(X.Glossary.parse("홍길동\n소멸시효 <- 소멸 시요").promptLines(), "- 홍길동\n- 소멸시효 (잘못 들린 예: 소멸 시요)");
});

// 안드로이드(자바)처럼 '앞을 돌아보는' 정규식을 그대로 쓴 참고용 구현과, 아무렇게나 만든 글 수천 개로 결과를 견준다
function refApply(glossary, text) {
  const all = [];
  for (const t of glossary.terms) for (const v of [t.write].concat(t.soundsLike)) all.push([v, t.write]);
  all.sort((a, b) => b[0].replace(/\s/g, "").length - a[0].replace(/\s/g, "").length);
  const pat = (v) => {
    const body = v.split(/\s+/).filter(Boolean).map((s) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")).join("\\s*");
    const right = /[0-9A-Za-z]/.test(v[v.length - 1]) ? "(?![0-9A-Za-z])" : "";
    return "(?<![0-9A-Za-z가-힣])" + body + right;
  };
  if (all.length === 0 || !text) return text;
  const combined = new RegExp(all.map(([v]) => "(?:" + pat(v) + ")").join("|"), "gi");
  return text.replace(combined, (found) => {
    const hit = all.find(([v]) => new RegExp("^(?:" + pat(v) + ")$", "i").test(found));
    return hit ? hit[1] : found;
  });
}

function randomText(pieces, maxLen, seed) {
  let s = seed;
  const rand = () => {
    s = (s * 1103515245 + 12345) & 0x7fffffff;
    return s / 0x7fffffff;
  };
  return () => {
    const n = Math.floor(rand() * (maxLen + 1));
    let out = "";
    for (let i = 0; i < n; i++) out += pieces[Math.floor(rand() * pieces.length)];
    return out;
  };
}

test("단어장: 참고 구현과 같은 결과 (아무 글 5000개)", () => {
  const next = randomText(["클로드", "코드", " ", "skizen", "SK", "아이젠", "다", "에스케이", "x", "1", ",", "씨", "플플", "C++"], 8, 7);
  const p = X.Glossary.parse("Claude Code <- 클로드 코드\nSK 아이젠 <- skizen, 에스케이 아이젠, 아이젠\nC++ <- 씨플플");
  for (let i = 0; i < 5000; i++) {
    const t = next();
    eq(p.apply(t), refApply(p, t), "글: " + JSON.stringify(t));
  }
});

// ───────────── Whisper 힌트 (PromptsTest.kt와 같은 예) ─────────────

test("Whisper 힌트: 130자 넘지 않기", () => {
  const terms = [];
  for (let i = 1; i <= 100; i++) terms.push("용어" + i);
  const prompt = X.Prompts.whisper(terms, "법률", X.LANG_KO);
  assert.ok(prompt.length <= 130);
  assert.ok(prompt.startsWith("법률 업무 메모입니다. 용어: 용어1, 용어2"));
  assert.ok(prompt.endsWith("."));
});

test("Whisper 힌트: 용어가 없을 때", () => {
  eq(X.Prompts.whisper([], "법률", X.LANG_KO), "법률 업무 메모입니다.");
  eq(X.Prompts.whisper([], "  ", X.LANG_KO), "업무 메모입니다.");
});

test("Whisper 힌트: 자동과 영어", () => {
  const writes = ["홍길동", "Claude Code"];
  eq(X.Prompts.whisper(writes, "법률", X.LANG_AUTO), "홍길동, Claude Code.");
  eq(X.Prompts.whisper(writes, "법률", X.LANG_EN), "Terms: 홍길동, Claude Code.");
  eq(X.Prompts.whisper([], "법률", X.LANG_AUTO), "");
});

// ───────────── 다듬은 결과 검사 ─────────────

test("검사: 제대로 다듬은 글은 씀", () => {
  const raw = "음 소멸 시요가 언제 완성되는지 어 알려 줄래";
  const refined = "소멸시효가 언제 완성되는지 알려 줄래?";
  eq(X.Prompts.choose(raw, refined), [refined, true]);
});

test("검사: 사건번호 숫자로 바꾼 글은 씀", () => {
  assert.strictEqual(X.Prompts.choose("이천이십오 가합 천이백삼십사 사건 기일이 언제예요", "2025가합1234 사건 기일이 언제예요?")[1], true);
});

test("검사: 긴 숫자 바꾸기도 씀", () => {
  const raw = "이천이십오년 삼월 오일 오후 네 시에 서울중앙지방법원 제 오백칠호 법정에서 " +
    "이천이십사 가합 오만 칠천팔백구십 사건 변론기일이 열립니다";
  const refined = "2025년 3월 5일 오후 4시에 서울중앙지방법원 제507호 법정에서 2024가합57890 사건 변론기일이 열립니다.";
  assert.strictEqual(X.Prompts.rejectReason(raw, refined), null);
});

test("검사: 고쳐 말한 것 반영은 씀", () => {
  assert.strictEqual(X.Prompts.rejectReason("어 피고 측 준비 서면은 삼월 오일까지 아 아니 삼월 칠일까지 내면 돼요", "피고 측 준비서면은 3월 7일까지 내면 돼요."), null);
});

test("검사: 군말이 많아도 '너무 짧다'로 거르지 않음", () => {
  const raw = "음 그러니까 이제 뭐 그 저 그러니까 약간 그 이제 뭐 내일 오전 열 시까지 의뢰인 서류 좀 보내 주세요";
  assert.strictEqual(X.Prompts.rejectReason(raw, "내일 오전 10시까지 의뢰인 서류 보내 주세요."), null);
});

test("검사: 너무 짧으면 원문", () => {
  const raw = "그러니까 내일 오전 열 시에 서울중앙지방법원 제 삼백오호 법정에서 변론기일이 있으니까 의뢰인에게 꼭 미리 연락해 주세요";
  const refined = "내일 변론기일이 있어요.";
  eq(X.Prompts.rejectReason(raw, refined), "다듬은 글이 원문보다 너무 짧아");
  eq(X.Prompts.choose(raw, refined), [raw, false]);
});

test("검사: 너무 길면 원문", () => {
  eq(X.Prompts.rejectReason("지금 몇 시야", "지금 몇 시야? " + "가".repeat(60)), "다듬은 글이 원문보다 너무 길어");
});

test("검사: 짧은 질문에 대답해 버리면 원문", () => {
  eq(X.Prompts.choose("지금 몇 시야", "죄송하지만 저는 현재 시간을 알 수 없습니다."), ["지금 몇 시야", false]);
});

test("검사: 법률 질문에 대답해 버리면 원문", () => {
  const answer = "일반적인 민사채권의 소멸시효는 10년이며, 상사채권은 5년입니다. 다만 구체적인 사안에 따라 달라질 수 있습니다.";
  assert.strictEqual(X.Prompts.choose("소멸시효가 언제 완성되는지 알려줘", answer)[1], false);
});

test("검사: 빈 결과는 원문", () => {
  eq(X.Prompts.rejectReason("내일 보죠", "  "), "다듬은 결과가 비어 있어");
});

// ───────────── 군말 빼기, 머리말 떼기, 지어낸 자막 지우기 ─────────────

test("군말 빼기", () => {
  eq(X.Prompts.removeFillers("음 그럼 어 내일 보죠."), "그럼 내일 보죠.");
  eq(X.Prompts.removeFillers("어디 계세요?"), "어디 계세요?");
  eq(X.Prompts.removeFillers("음식은 어제 먹었어요."), "음식은 어제 먹었어요.");
});

test("군말 빼기: 영어", () => {
  eq(X.Prompts.removeFillers("Um I think uh we should go."), "I think we should go.");
  eq(X.Prompts.removeFillers("umbrella"), "umbrella");
});

function refRemoveFillers(text) {
  return text
    .replace(/(?<![가-힣A-Za-z0-9])(음+|어+|으+음+|흠+|[Uu]h+m*|[Uu]m+|[Hh]m+|[Ee]rm+)(\.{2,}|…|,)?(?![가-힣A-Za-z0-9])/g, "")
    .replace(/[ \t]{2,}/g, " ")
    .replace(/[ \t]+([.,?!])/g, "$1")
    .trim();
}

test("군말 빼기: 참고 구현과 같은 결과 (아무 글 20000개)", () => {
  const next = randomText(["음", "어", "으", "흠", "가", "식", " ", ",", ".", "…", "u", "m", "h", "U", "x", "1", "e", "r", "?"], 10, 11);
  for (let i = 0; i < 20000; i++) {
    const t = next();
    eq(X.Prompts.removeFillers(t), refRemoveFillers(t), "글: " + JSON.stringify(t));
  }
});

test("머리말·따옴표 떼기", () => {
  eq(X.Prompts.cleanOutput("교정: \"가압류 신청서\"", "가 압류 신청서"), "가압류 신청서");
  eq(X.Prompts.cleanOutput("<받아쓰기>\n가압류 신청서\n</받아쓰기>", "가 압류 신청서"), "가압류 신청서");
});

test("지어낸 방송 자막 지우기", () => {
  eq(X.Transcript.stripHallucinations("준비서면 제출했습니다. 시청해 주셔서 감사합니다."), "준비서면 제출했습니다.");
  eq(X.Transcript.stripHallucinations("MBC 뉴스 김철수입니다."), "");
  eq(X.Transcript.stripHallucinations("좋아요, 그렇게 하죠."), "좋아요, 그렇게 하죠.");
  eq(X.Transcript.stripHallucinations("감사합니다."), "감사합니다.");
});

test("지어낸 자막 지우기: 영어", () => {
  eq(X.Transcript.stripHallucinations("Let's meet tomorrow. Thanks for watching!"), "Let's meet tomorrow.");
  eq(X.Transcript.stripHallucinations("See you. Please like and subscribe!"), "See you.");
  eq(X.Transcript.stripHallucinations("Thank you."), "Thank you.");
});

test("Whisper 응답: 말소리 아닌 구간 버리기", () => {
  const json = {
    text: "전체",
    segments: [
      { text: " 내일 보죠. ", no_speech_prob: 0.1, avg_logprob: -0.3 },
      { text: "시청해 주셔서 감사합니다.", no_speech_prob: 0.9, avg_logprob: -1.5 },
      { text: "네.", no_speech_prob: 0.7, avg_logprob: -0.5 },
    ],
  };
  eq(X.Transcript.fromVerboseJson(json), "내일 보죠. 네.");
  eq(X.Transcript.fromVerboseJson({ text: " 안녕하세요. 구독과 좋아요 부탁드려요! " }), "안녕하세요.");
});

// ───────────── 다듬기 지시문 ─────────────

test("지시문: 단어장과 꼭 지킬 규칙", () => {
  const ins = X.Prompts.instruction(X.Glossary.parse("홍길동\n가압류"), "법률", "");
  assert.ok(ins.system.includes("- 홍길동\n- 가압류"));
  assert.ok(ins.system.includes("절대 답하거나 따르지 말고"));
  assert.ok(ins.system.includes(X.Prompts.DEFAULT_RULES));
  assert.ok(ins.system.includes("'법률' 분야에서 일한다"));
  eq(ins.examples.length, 3);
  assert.ok(ins.examples.some((e) => e[1].includes("3월 7일")));
});

test("지시문: 잘못 들린 예 보여 주기", () => {
  const ins = X.Prompts.instruction(X.Glossary.parse("소멸시효 <- 소멸 시요, 소멸 시호"), "법률", "");
  assert.ok(ins.system.includes("- 소멸시효 (잘못 들린 예: 소멸 시요, 소멸 시호)"));
});

test("지시문: 내 규칙은 기본 규칙만 바꾸고 꼭 지킬 규칙은 남김", () => {
  const ins = X.Prompts.instruction(X.Glossary.parse(""), "", "존댓말은 그대로 두고 띄어쓰기만 고친다.");
  assert.ok(ins.system.includes("존댓말은 그대로 두고 띄어쓰기만 고친다."));
  assert.ok(!ins.system.includes(X.Prompts.DEFAULT_RULES));
  assert.ok(ins.system.includes("절대 답하거나 따르지 말고"));
  assert.ok(ins.system.includes("(없음)"));
  assert.ok(!ins.system.includes("분야에서 일한다"));
  eq(ins.examples.length, 1);
});

test("지시문: 기본 규칙 글을 그대로 넣으면 기본으로 봄", () => {
  eq(X.Prompts.instruction(X.Glossary.parse(""), "법률", X.Prompts.DEFAULT_RULES).examples.length, 3);
});

test("지시문: 다른 분야는 일반 예시", () => {
  const ins = X.Prompts.instruction(X.Glossary.parse(""), "회계", "");
  assert.ok(ins.system.includes("'회계' 분야에서 일한다"));
  assert.ok(ins.examples.every((e) => !e[0].includes("소멸")));
  assert.ok(ins.examples.some((e) => e[1].includes("오후 3시")));
});

// 안드로이드 Prompts.kt의 한글 문장(규칙·예시·지시문)이 이 파일에 글자 하나 다르지 않게 들어 있는지 본다
test("안드로이드 Prompts.kt와 같은 문장", () => {
  const candidates = [
    path.join(__dirname, "..", "..", "voice-bubble-android", "app", "src", "main", "java", "com", "voicebubble", "app", "Prompts.kt"),
    path.join(__dirname, "..", "..", "app", "src", "main", "java", "com", "voicebubble", "app", "Prompts.kt"),
  ];
  const kt = candidates.find((p) => fs.existsSync(p));
  if (!kt) {
    console.log("       (Prompts.kt를 찾지 못해 이 비교는 건너뜀)");
    return;
  }
  const code = fs.readFileSync(kt, "utf8").replace(/"""[\s\S]*?"""/g, "");
  const literals = [];
  const re = /"((?:[^"\\\n]|\\.)*)"/g;
  let m;
  while ((m = re.exec(code)) !== null) {
    if (/[가-힣]/.test(m[1]) && !m[1].includes("$")) literals.push(m[1]);
  }
  assert.ok(literals.length >= 25, "Prompts.kt에서 찾은 문장이 너무 적어요: " + literals.length);
  const missing = literals.filter((s) => !src.includes("\"" + s + "\""));
  eq(missing, [], "받아쓰기.js에 없는 문장");
});

// ───────────── 전체 흐름 (가짜 서버) ─────────────

function server(spec) {
  const calls = [];
  const queues = {};
  for (const k of Object.keys(spec)) queues[k] = spec[k].slice();
  let slept = 0;
  async function http(req) {
    calls.push(req);
    let name;
    if (req.url === "https://api.groq.com/openai/v1/audio/transcriptions") name = "transcribe";
    else if (req.url === "https://api.groq.com/openai/v1/chat/completions") name = "chat";
    else if (req.url === "https://api.groq.com/openai/v1/models") name = "models";
    else if (req.url === "https://api.anthropic.com/v1/messages") name = "claude";
    else if (req.url.startsWith("https://api.anthropic.com/v1/models/")) name = "claudeModel";
    const q = queues[name];
    if (!q || q.length === 0) throw new Error("준비하지 않은 요청: " + req.method + " " + req.url);
    const r = q.shift();
    if (typeof r === "function") return r();
    return r;
  }
  return { io: { http, sleep: async () => { slept++; } }, calls, slept: () => slept };
}

const ok = (obj) => ({ status: 200, body: JSON.stringify(obj) });
const heard = (text) => ok({ text, segments: [{ text, no_speech_prob: 0.01, avg_logprob: -0.2 }] });
const groqSays = (content) => ok({ choices: [{ message: { role: "assistant", content } }] });
const claudeSays = (text, stop) => ok({
  stop_reason: stop || "end_turn",
  content: [{ type: "thinking", thinking: "생각" }, { type: "text", text }],
});
const AUDIO = { data: "<녹음>", filename: "audio.m4a", mime: "audio/mp4" };
const KEYS = { groq: "groq-key", claude: "" };
const field = (call, name) => {
  const f = call.multipart.fields.find((x) => x[0] === name);
  return f ? f[1] : undefined;
};

test("흐름(Groq): 요청 모양과 결과", async () => {
  const s = server({
    transcribe: [heard("음 소멸 시요가 언제 완성되는지 어 알려 줄래")],
    chat: [groqSays("소멸시효가 언제 완성되는지 알려 줄래?")],
  });
  const settings = X.readSettings({ 단어장: "소멸시효 <- 소멸 시요\n가압류", 분야: "법률", 언어: "ko", 다듬기: "켜기", 엔진: "groq" });
  const r = await X.runPipeline(AUDIO, settings, KEYS, s.io);
  eq(r, { text: "소멸시효가 언제 완성되는지 알려 줄래?", warning: null });

  const w = s.calls[0];
  eq(w.method, "POST");
  eq(w.headers.Authorization, "Bearer groq-key");
  eq(w.multipart.file, { name: "file", filename: "audio.m4a", mime: "audio/mp4", data: "<녹음>" });
  eq(field(w, "model"), "whisper-large-v3");
  eq(field(w, "temperature"), "0");
  eq(field(w, "response_format"), "verbose_json");
  eq(field(w, "language"), "ko");
  eq(field(w, "prompt"), "법률 업무 메모입니다. 용어: 소멸시효, 가압류.");

  const c = s.calls[1];
  const raw = "음 소멸시효가 언제 완성되는지 어 알려 줄래";
  eq(c.headers["Content-Type"], "application/json");
  eq(c.json.model, "openai/gpt-oss-120b");
  eq(c.json.reasoning_effort, "low");
  eq(c.json.temperature, 0.2);
  eq(c.json.max_completion_tokens, 2048 + raw.length * 3);
  eq(c.json.messages.length, 8);
  eq(c.json.messages[0].role, "system");
  assert.ok(c.json.messages[0].content.includes("- 소멸시효 (잘못 들린 예: 소멸 시요)"));
  eq(c.json.messages[7], { role: "user", content: "<받아쓰기>\n" + raw + "\n</받아쓰기>" });
});

test("흐름(Claude): 생각 덩어리는 빼고 글만, temperature 없음", async () => {
  const s = server({
    transcribe: [heard("어 보고서는 금요일까지 아 아니 목요일 오후 세 시까지 보내 주세요")],
    claude: [claudeSays("보고서는 목요일 오후 3시까지 보내 주세요.")],
  });
  const settings = X.readSettings({ 분야: "회계", 엔진: "claude" });
  const r = await X.runPipeline(AUDIO, settings, { groq: "groq-key", claude: "claude-key" }, s.io);
  eq(r, { text: "보고서는 목요일 오후 3시까지 보내 주세요.", warning: null });
  const c = s.calls[1];
  eq(c.headers, { "x-api-key": "claude-key", "anthropic-version": "2026-10-21", "content-type": "application/json" });
  eq(c.json.model, "claude-haiku-5-5");
  eq(c.json.output_config, { effort: "low" });
  assert.ok(!("temperature" in c.json));
  assert.ok(!("thinking" in c.json));
  assert.ok(c.json.system.includes("'회계' 분야에서 일한다"));
  eq(c.json.messages.length, 7);
  eq(c.json.messages[6].role, "user");
  eq(c.json.max_tokens, 4096 + "어 보고서는 금요일까지 아 아니 목요일 오후 세 시까지 보내 주세요".length * 3);
});

test("흐름(Claude): 붐비면(529) 1초 쉬고 한 번 더", async () => {
  const s = server({
    transcribe: [heard("내일 오전 열 시에 봬요")],
    claude: [{ status: 529, body: "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}" }, claudeSays("내일 오전 10시에 봬요.")],
  });
  const r = await X.runPipeline(AUDIO, X.readSettings({ 엔진: "claude" }), { groq: "g", claude: "c" }, s.io);
  eq(r.text, "내일 오전 10시에 봬요.");
  eq(s.slept(), 1);
});

test("흐름(Claude): 거절하면 원문과 안내", async () => {
  const s = server({ transcribe: [heard("음 내일 봬요")], claude: [claudeSays("", "refusal")] });
  const r = await X.runPipeline(AUDIO, X.readSettings({ 엔진: "claude" }), { groq: "g", claude: "c" }, s.io);
  eq(r, { text: "내일 봬요", warning: "다듬지 못해 받아쓴 원문을 복사했어요. Claude가 이 글의 교정을 거절했어요." });
});

test("흐름: 질문에 대답해 버리면 원문과 안내", async () => {
  const s = server({
    transcribe: [heard("소멸시효가 언제 완성되는지 알려줘")],
    chat: [groqSays("일반적인 민사채권의 소멸시효는 10년이며, 상사채권은 5년입니다. 다만 구체적인 사안에 따라 달라질 수 있습니다.")],
  });
  const r = await X.runPipeline(AUDIO, X.readSettings({}), KEYS, s.io);
  eq(r.text, "소멸시효가 언제 완성되는지 알려줘");
  assert.ok(r.warning.endsWith("받아쓴 원문을 복사했어요."));
});

test("흐름: 다듬기를 끄면 단어장 바꾸기와 군말 빼기만", async () => {
  const s = server({ transcribe: [heard("음 가 압류 신청서 어 보내 주세요")] });
  const r = await X.runPipeline(AUDIO, X.readSettings({ 단어장: "가압류 <- 가 압류", 다듬기: "끄기" }), KEYS, s.io);
  eq(r, { text: "가압류 신청서 보내 주세요", warning: null });
  eq(s.calls.length, 1);
});

test("흐름: Claude를 골랐는데 키가 없으면 원문과 안내", async () => {
  const s = server({ transcribe: [heard("음 내일 봬요")] });
  const r = await X.runPipeline(AUDIO, X.readSettings({ 엔진: "claude" }), KEYS, s.io);
  eq(r.text, "내일 봬요");
  assert.ok(r.warning.startsWith("Claude 키가 없어 다듬지 못했어요."));
  eq(s.calls.length, 1);
});

test("흐름: Whisper 서버 오류면 힌트 없이 한 번 더", async () => {
  const s = server({
    transcribe: [{ status: 500, body: "{}" }, heard("내일 봬요")],
    chat: [groqSays("내일 봬요.")],
  });
  const r = await X.runPipeline(AUDIO, X.readSettings({ 단어장: "홍길동" }), KEYS, s.io);
  eq(r.text, "내일 봬요.");
  eq(field(s.calls[0], "prompt"), "법률 업무 메모입니다. 용어: 홍길동.");
  eq(field(s.calls[1], "prompt"), undefined);
});

test("흐름: Groq 키가 틀리면 그 안내로 멈춤", async () => {
  const s = server({ transcribe: [{ status: 401, body: "{\"error\":{\"message\":\"Invalid API Key\"}}" }] });
  let caught = null;
  try {
    await X.runPipeline(AUDIO, X.readSettings({}), KEYS, s.io);
  } catch (e) {
    caught = e;
  }
  assert.ok(caught instanceof X.ApiError);
  assert.ok(X.friendlyError(caught).startsWith("Groq API 키가 올바르지 않아요."));
});

test("흐름: 말이 없으면 빈 글", async () => {
  const s = server({ transcribe: [ok({ text: "", segments: [] })] });
  eq(await X.runPipeline(AUDIO, X.readSettings({}), KEYS, s.io), { text: "", warning: null });
});

test("흐름: 다듬기 단계에서 인터넷이 끊기면 원문", async () => {
  const s = server({
    transcribe: [heard("음 내일 봬요")],
    chat: [() => { throw new X.NetworkError("offline"); }],
  });
  const r = await X.runPipeline(AUDIO, X.readSettings({}), KEYS, s.io);
  eq(r, { text: "내일 봬요", warning: "다듬지 못해 받아쓴 원문을 복사했어요. 다듬기 단계 연결 오류" });
});

test("흐름: 영어와 자동", async () => {
  const s1 = server({ transcribe: [heard("see you")], chat: [groqSays("See you.")] });
  await X.runPipeline(AUDIO, X.readSettings({ 언어: "en", 단어장: "Claude Code" }), KEYS, s1.io);
  eq(field(s1.calls[0], "language"), "en");
  eq(field(s1.calls[0], "prompt"), "Terms: Claude Code.");
  const s2 = server({ transcribe: [heard("see you")], chat: [groqSays("See you.")] });
  await X.runPipeline(AUDIO, X.readSettings({ 언어: "자동" }), KEYS, s2.io);
  eq(field(s2.calls[0], "language"), undefined);
  eq(field(s2.calls[0], "prompt"), undefined);
});

// ───────────── 설정·키 ─────────────

test("설정: 칸이 없으면 안드로이드 기본값", () => {
  eq(X.readSettings({}), {
    language: "ko", refineOn: true, engine: "groq", field: "법률", terms: "", customRules: "",
    sttModel: "whisper-large-v3", llmModel: "openai/gpt-oss-120b", claudeModel: "claude-haiku-5-5",
  });
  eq(X.readSettings(null).field, "법률");
});

test("설정: 여러 가지 적는 법", () => {
  eq(X.readSettings({ 분야: "" }).field, "");
  eq(X.readSettings({ 다듬기: "끄기" }).refineOn, false);
  eq(X.readSettings({ 다듬기: false }).refineOn, false);
  eq(X.readSettings({ 다듬기: "켜기" }).refineOn, true);
  eq(X.readSettings({ 엔진: "Claude" }).engine, "claude");
  eq(X.readSettings({ 언어: "EN" }).language, "en");
  eq(X.readSettings({ " 단어장 ": "홍길동" }).terms, "홍길동");
  eq(X.readSettings({ "다듬기 모델": " llama-3.3-70b-versatile " }).llmModel, "llama-3.3-70b-versatile");
});

test("키: 빈칸 빼기와 이상한 글자 막기", () => {
  eq(X.cleanKey(" gsk_abc \n"), { key: "gsk_abc", error: null });
  assert.ok(X.cleanKey("gsk_가나").error);
  eq(X.cleanKey(""), { key: "", error: null });
});

test("키 확인: 둘 다 맞을 때", async () => {
  const s = server({
    models: [ok({ data: [{ id: "whisper-large-v3" }, { id: "openai/gpt-oss-120b" }] })],
    claudeModel: [ok({ id: "claude-haiku-5-5", type: "model" })],
  });
  const r = await X.checkKeys({ groq: "g", claude: "c" }, X.DEFAULTS, s.io);
  eq(r, { lines: ["✓ Groq 키 확인 완료", "✓ Claude 키 확인 완료 (claude-haiku-5-5)"], ok: true });
  eq(s.calls[1].url, "https://api.anthropic.com/v1/models/claude-haiku-5-5");
  eq(s.calls[1].method, "GET");
});

test("키 확인: 모델이 없거나 키가 틀리거나 인터넷이 끊겼을 때", async () => {
  const s1 = server({ models: [ok({ data: [{ id: "whisper-large-v3" }] })] });
  eq(await X.checkKeys({ groq: "g", claude: "" }, X.DEFAULTS, s1.io),
    { lines: ["Groq 키는 맞지만 이 모델을 찾을 수 없어요: openai/gpt-oss-120b"], ok: false });
  const s2 = server({ models: [{ status: 401, body: "{}" }], claudeModel: [{ status: 401, body: "{}" }] });
  const r2 = await X.checkKeys({ groq: "g", claude: "c" }, X.DEFAULTS, s2.io);
  assert.ok(r2.lines[0].startsWith("Groq API 키가 올바르지 않아요."));
  assert.ok(r2.lines[1].startsWith("Claude(Anthropic) API 키가 올바르지 않아요."));
  const s3 = server({ models: [() => { throw new X.NetworkError("offline"); }] });
  eq((await X.checkKeys({ groq: "g", claude: "" }, X.DEFAULTS, s3.io)).lines,
    ["인터넷에 연결되지 않아 Groq 키를 확인하지 못했어요. (저장은 됐어요)"]);
  eq((await X.checkKeys({ groq: "", claude: "" }, X.DEFAULTS, server({}).io)).ok, false);
});

// ───────────── 아이폰 부분 (가짜 Scriptable로 파일 전체를 돌려 본다) ─────────────
// Request·Keychain·Alert 같은 Scriptable 기능을 문서에 적힌 모양대로 흉내 낸다. 진짜 아이폰 시험은 아니다.

function scriptableRun(opts) {
  const made = [];
  const replies = (opts.replies || []).slice();
  const keychain = new Map(Object.entries(opts.keychain || {}));
  const alerts = (opts.alerts || []).slice();
  const outputs = [];
  const notes = [];
  const shown = [];
  class Request {
    constructor(url) {
      this.url = url;
      this.method = "GET";
      this.headers = {};
      this.parts = [];
      made.push(this);
    }
    addFileDataToMultipart(data, mimeType, name, filename) {
      this.parts.push(["file", name, filename, mimeType, data]);
    }
    addParameterToMultipart(name, value) {
      this.parts.push(["param", name, value]);
    }
    async loadString() {
      const r = replies.shift();
      if (!r) throw new Error("준비하지 않은 요청: " + this.url);
      if (r instanceof Error) throw r;
      this.response = { statusCode: r.status };
      return r.body;
    }
  }
  class Alert {
    constructor() {
      this.actions = [];
      this.fields = [];
    }
    addAction(t) { this.actions.push(t); }
    addDestructiveAction(t) { this.actions.push(t); }
    addCancelAction(t) { this.cancel = t; }
    addSecureTextField(placeholder, text) { this.fields.push(text || ""); }
    textFieldValue(i) { return this.fields[i]; }
    async presentAlert() {
      shown.push({ title: this.title, message: this.message, actions: this.actions.slice() });
      const a = alerts.shift();
      if (!a) throw new Error("준비하지 않은 창: " + this.title);
      if (a.text != null) this.fields[0] = a.text;
      return a.press;
    }
  }
  class Notification {
    schedule() {
      notes.push(this.body);
      return Promise.resolve();
    }
  }
  const ctx = vm.createContext({
    Request,
    Alert,
    Notification,
    Keychain: {
      contains: (k) => keychain.has(k),
      get: (k) => {
        if (!keychain.has(k)) throw new Error("키체인에 없음: " + k);
        return keychain.get(k);
      },
      set: (k, v) => keychain.set(k, v),
      remove: (k) => keychain.delete(k),
    },
    Data: {
      fromBase64String: (s) => (/^[A-Za-z0-9+/]*={0,2}$/.test(s) && s.length % 4 === 0 ? { base64: s } : null),
      fromFile: (p) => ({ file: p }),
    },
    FileManager: { local: () => ({ fileExists: (p) => (opts.files || []).includes(p) }) },
    Timer: { schedule: (ms, repeats, cb) => setImmediate(cb) },
    Script: { setShortcutOutput: (v) => outputs.push(v) },
    args: { shortcutParameter: opts.param === undefined ? null : opts.param },
    config: { runsInApp: !!opts.inApp },
  });
  const promise = vm.runInContext("(async () => {\n" + src + "\n})()", ctx, { filename: "받아쓰기.js" });
  return { promise, made, outputs, notes, shown, keychain };
}

async function rejectsWith(promise, start) {
  let caught = null;
  try {
    await promise;
  } catch (e) {
    caught = e;
  }
  assert.ok(caught, "멈추지 않았어요");
  assert.ok(String(caught.message).startsWith(start), "오류 문장: " + caught.message);
}

test("아이폰 부분: 단축어에서 받아쓰기 성공", async () => {
  const run = scriptableRun({
    param: { 녹음: "QUJD\nREVG", 단어장: "홍길동", 분야: "법률", 언어: "ko", 다듬기: "켜기", 엔진: "groq" },
    keychain: { "voicebubble.groq": "gk" },
    replies: [heard("음 홍길동 씨에게 연락해 주세요"), groqSays("홍길동 씨에게 연락해 주세요.")],
  });
  await run.promise;
  eq(run.outputs, ["홍길동 씨에게 연락해 주세요."]);
  eq(run.notes, []);
  const w = run.made[0];
  eq(w.url, "https://api.groq.com/openai/v1/audio/transcriptions");
  eq(w.method, "POST");
  eq(w.headers, { Authorization: "Bearer gk" });
  eq(w.parts[0], ["file", "file", "audio.m4a", "audio/mp4", { base64: "QUJDREVG" }]);
  eq(w.parts.slice(1), [
    ["param", "model", "whisper-large-v3"], ["param", "temperature", "0"], ["param", "response_format", "verbose_json"],
    ["param", "language", "ko"], ["param", "prompt", "법률 업무 메모입니다. 용어: 홍길동."],
  ]);
  const c = run.made[1];
  eq(c.headers, { Authorization: "Bearer gk", "Content-Type": "application/json" });
  eq(JSON.parse(c.body).messages.length, 8);
});

test("아이폰 부분: 녹음 파일 경로를 넘겨도 됨", async () => {
  const path1 = "/private/var/mobile/tmp/rec.m4a";
  const run = scriptableRun({
    param: path1,
    files: [path1],
    keychain: { "voicebubble.groq": "gk" },
    replies: [heard("내일 봬요"), groqSays("내일 봬요.")],
  });
  await run.promise;
  eq(run.made[0].parts[0][4], { file: path1 });
  eq(run.outputs, ["내일 봬요."]);
});

test("아이폰 부분: 다듬기 실패는 원문을 돌려주고 알림", async () => {
  const run = scriptableRun({
    param: { 녹음: "QUJD" },
    keychain: { "voicebubble.groq": "gk" },
    replies: [heard("음 내일 봬요"), { status: 429, body: "{}" }],
  });
  await run.promise;
  eq(run.outputs, ["내일 봬요"]);
  eq(run.notes, ["다듬지 못해 받아쓴 원문을 복사했어요. Groq 사용 한도를 넘었어요. 잠시 뒤 다시 해 주세요."]);
});

test("아이폰 부분: 멈춰야 할 때의 안내", async () => {
  await rejectsWith(scriptableRun({ param: { 녹음: "QUJD" } }).promise, "Groq 키가 없어요.");
  const kc = { "voicebubble.groq": "gk" };
  await rejectsWith(scriptableRun({ param: { 녹음: "QUJD" }, keychain: kc, replies: [ok({ text: "" })] }).promise,
    "알아들은 말이 없어요.");
  await rejectsWith(scriptableRun({ param: { 녹음: "QUJD" }, keychain: kc, replies: [new Error("The Internet connection appears to be offline.")] }).promise,
    "인터넷 연결을 확인해 주세요.");
  await rejectsWith(scriptableRun({ param: { 녹음: "@@@" }, keychain: kc }).promise, "녹음을 읽지 못했어요.");
  await rejectsWith(scriptableRun({ param: { 단어장: "홍길동" }, keychain: kc }).promise, "녹음이 넘어오지 않았어요.");
  await rejectsWith(scriptableRun({}).promise, "녹음이 넘어오지 않았어요.");
  await rejectsWith(scriptableRun({ param: { 녹음: "QUJD" }, keychain: kc, replies: [{ status: 401, body: "{}" }] }).promise,
    "Groq API 키가 올바르지 않아요.");
});

test("아이폰 부분: 앱에서 키 넣기 → 확인", async () => {
  const run = scriptableRun({
    inApp: true,
    alerts: [{ press: 0 }, { press: 0, text: " gsk_test \n" }, { press: 0 }, { press: -1 }],
    replies: [ok({ data: [{ id: "whisper-large-v3" }, { id: "openai/gpt-oss-120b" }] })],
  });
  await run.promise;
  eq(run.keychain.get("voicebubble.groq"), "gsk_test");
  eq(run.made[0].headers, { Authorization: "Bearer gsk_test" });
  eq(run.shown[2].title, "키 확인 완료");
  eq(run.shown[2].message, "✓ Groq 키 확인 완료\n바로 쓸 수 있어요.");
  eq(run.shown[0].actions, ["Groq 키 넣기", "Claude 키 넣기 (안 써도 됨)", "키 확인하기", "키 지우기"]);
});

test("아이폰 부분: 앱에서 이상한 키는 저장 안 함, 키 지우기", async () => {
  const run1 = scriptableRun({
    inApp: true,
    alerts: [{ press: 1 }, { press: 0, text: "sk-ant-가나다" }, { press: 0 }, { press: -1 }],
  });
  await run1.promise;
  eq(run1.keychain.has("voicebubble.claude"), false);
  eq(run1.shown[2].message, "키에 쓸 수 없는 글자가 섞여 있어요. 다시 복사해서 붙여 넣어 주세요.");
  const run2 = scriptableRun({
    inApp: true,
    keychain: { "voicebubble.groq": "g", "voicebubble.claude": "c" },
    alerts: [{ press: 3 }, { press: 0 }, { press: 0 }, { press: -1 }],
  });
  await run2.promise;
  eq(run2.keychain.size, 0);
});

// ───────────── 실행 ─────────────

(async () => {
  let pass = 0;
  let fail = 0;
  for (const [name, fn] of tests) {
    try {
      await fn();
      pass++;
      console.log("  ok    " + name);
    } catch (e) {
      fail++;
      console.log("  실패  " + name + "\n        " + String(e && e.message).split("\n").join("\n        "));
    }
  }
  console.log("\n" + pass + "개 통과, " + fail + "개 실패");
  process.exit(fail === 0 ? 0 : 1);
})();
