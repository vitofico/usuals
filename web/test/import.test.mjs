import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { markdownDocument, ingredient, combineIngredient, shortfall, sharedLine } from '../src/import.mjs';
import { ImageModel, modelItems } from '../src/image-model.mjs';
import { preparePhoto, PhotoCamera } from '../src/photo.mjs';
const folder = new URL('../../core/parse/src/main/resources/input-language/', import.meta.url);
const packs = readdirSync(folder).filter(f => f.endsWith('.properties')).map(f => Object.fromEntries(readFileSync(new URL(f, folder), 'utf8').split('\n').filter(l => l.includes('=') && !l.startsWith('#')).map(l => [l.slice(0,l.indexOf('=')), l.slice(l.indexOf('=')+1)])));
const challenge = { image: 'data:image/png;base64,cHJvYmU=', colours: ['red','green','blue','yellow','white','black'] };
const image = 'data:image/jpeg;base64,cGhvdG8=';
const response = content => new Response(JSON.stringify({ choices: [{ message: { content: JSON.stringify(content) } }] }));
function fixture(limit = 3) {
  const sent = [], model = new ImageModel({ origins: ['https://model.invalid'], challenge: async () => challenge,
    fetcher: async (url, options) => { sent.push({url, ...options}); return response(sent.length === 1 ? {colours: challenge.colours} : {items:[{name:'milk',amount:2,unit:'LITRE'}]}); } });
  model.connect({endpoint:'https://model.invalid/v1',model:'synthetic',apiKey:'synthetic-key',limit});
  return {model,sent};
}
test('pasted notes support plain lines, copied bullets and standalone checkboxes locally', () => {
  assert.deepEqual(markdownDocument('# Shopping\n\n2 l milk\n6 eggs\n\n2 kg apples', packs).entries, ['2 l milk','6 eggs','2 kg apples']);
  assert.deepEqual(markdownDocument('milk\r\neggs\rbread\u2028apples\u2029pears', packs).entries, ['milk','eggs','bread','apples','pears']);
  assert.deepEqual(markdownDocument('Shopping list\n\n• 2 l milk\n◦ eggs\n☐ apples\n☑ bought bread\n☒ bought salt\n[ ] pears\n[x] bought rice', packs).entries, ['2 l milk','eggs','apples','pears']);
  assert.deepEqual(markdownDocument('Shopping list\n☑ milk\n[x] bread', packs).entries, []);
  assert.deepEqual(markdownDocument('milk\n[x] bought bread\neggs\n• apples\n☐ pears', packs).entries, ['milk','eggs','apples','pears']);
  assert.deepEqual(markdownDocument('# Soup\n## Ingredients\n2 onions\n1 l water\n## Method\nBoil\n- stir', packs).entries, ['2 onions','1 l water']);
  for (const [ingredients, method] of [['Ingredients','Method'], ['Ingredientes','Preparación'], ['Ingredienti','Procedimento'], ['Ingrédients','Préparation'], ['Zutaten','Zubereitung']])
    assert.deepEqual(markdownDocument(`${ingredients}:\n2 onions\n1 l water\n${method}:\nBoil for ten minutes`, packs).entries, ['2 onions','1 l water']);
  assert.deepEqual(markdownDocument('# Shopping\n2 l milk\n```\nprivate notes\n```\n> quoted text\neggs\nhttps://example.invalid', packs).entries, ['2 l milk','eggs']);
  assert.throws(() => markdownDocument('milk\n'.repeat(151), packs));
});
test('Markdown reads explicit unchecked entries, sections and language packs without rendering', () => {
  const doc = markdownDocument('---\ntitle: private\n---\n# Soup\n## Ingredients\n- [ ] **2 kg tomatoes**\n- [x] oil\n### Dressing\n- [salt](https://invalid)\n## Method\n1. Cook it\n```\n- not food\n```', packs);
  assert.deepEqual(doc, {title:'Soup',entries:['2 kg tomatoes','salt']});
  for (const heading of ['Ingredientes','Ingredienti','Ingrédients','Zutaten']) assert.deepEqual(markdownDocument(`${heading}\n---\n- onions`, packs).entries,['onions']);
  assert.deepEqual(markdownDocument('```\n# Ingredients\n```\n- bread', packs).entries,['bread']);
  assert.throws(() => markdownDocument('- milk\n'.repeat(151), packs));
  assert.throws(() => markdownDocument('x'.repeat(30001), packs));
  assert.equal(ingredient('2 kg tomatoes, chopped',packs).quantity,2);
  assert.equal(ingredient('1/2 kg tomatoes',packs).quantity,.5);
  assert.equal(ingredient('½ kg tomatoes',packs).quantity,.5);
  assert.equal(ingredient('2 cups flour',packs).quantity,null);
  assert.equal(ingredient('fünf Stück Äpfel',packs).quantity,5);
  assert.equal(ingredient('2 cuillères à soupe de farine',packs).name,'farine');
  assert.equal(ingredient('2 cuillères à soupe de farine',packs).quantity,null);
  assert.equal(ingredient('2 dozen eggs',packs).quantity,24);
});
test('photo connection verifies synthetic pixels before a distinct explicit upload, uses no ambient credentials', async () => {
  const {model,sent}=fixture(); assert.equal(sent.length,0);
  await model.check(); assert.equal(sent.length,1); assert.equal(model.status.verified,true);
  const items=await model.read(image); assert.equal(items[0].name,'milk'); assert.equal(sent.length,2);
  assert.equal(sent[0].body.includes('cGhvdG8='),false);
  assert.equal(sent[1].body.includes('cGhvdG8='),true);
  assert.equal(sent[1].redirect,'error'); assert.equal(sent[1].credentials,'omit');
  assert.equal(sent[1].referrerPolicy,'no-referrer'); assert.equal(sent[1].headers.Authorization,'Bearer synthetic-key');
  assert.equal(JSON.stringify(model).includes('synthetic-key'),false);
  await model.read(image); await assert.rejects(model.read(image),e=>e.code==='importModelBudget');
  assert.equal(sent.length,3); model.disconnect(); await assert.rejects(model.read(image),e=>e.code==='importModelMissing');
});
test('failed replacement invalidates the previously verified provider', async () => {
  const {model,sent}=fixture(); await model.check();
  assert.throws(()=>model.connect({endpoint:'https://disallowed.invalid/v1',model:'other'}));
  assert.equal(model.status.verified,false); await assert.rejects(model.read(image),e=>e.code==='importModelMissing'); assert.equal(sent.length,1);
});
test('text-only or oversized replies cannot enable photo upload', async () => {
  let calls=0;
  const model=new ImageModel({origins:['https://model.invalid'],challenge:async()=>challenge,fetcher:async()=>{calls++;return response({ok:1});}});
  model.connect({endpoint:'https://model.invalid/v1',model:'text'});
  await assert.rejects(model.read(image),e=>e.code==='importModelImages'); assert.equal(calls,1);
  model.fetcher=async()=>new Response('x'.repeat(512001));
  await assert.rejects(model.read(image),e=>e.code==='importModelOutput');
  assert.equal(modelItems('{"items":[{"name":"salt","unit":"GRAM"}]}')[0].quantity,null);
});
test('disconnect cancels an in-flight probe and cannot verify a stale connection', async () => {
  let resolve;
  const model=new ImageModel({origins:['https://model.invalid'],challenge:async()=>challenge,fetcher:async(_url,options)=>new Promise((yes,no)=>{resolve=yes;options.signal.addEventListener('abort',()=>no(new Error('aborted')));})});
  model.connect({endpoint:'https://model.invalid/v1',model:'test'}); const check=model.check();
  await new Promise(r=>setImmediate(r)); model.disconnect(); await assert.rejects(check,e=>e.code==='cancelled');
  assert.equal(model.status.configured,false); assert.equal(model.status.verified,false);
});
test('compressed image bombs are rejected before invoking a decoder', async () => {
  const bytes=new Uint8Array(33); bytes.set([137,80,78,71,13,10,26,10]);const view=new DataView(bytes.buffer);
  view.setUint32(16,12000);view.setUint32(20,12000);
  let decoded=false; const original=globalThis.createImageBitmap;globalThis.createImageBitmap=async()=>{decoded=true;};
  try { await assert.rejects(preparePhoto(new Blob([bytes])),e=>e.code==='importTooLarge'); assert.equal(decoded,false); }
  finally { globalThis.createImageBitmap=original; }
});
test('camera stop handles late permission and capture export failures', async () => {
  let permission,stopped=0;const stream={getTracks:()=>[{stop:()=>stopped++}]};
  const camera=new PhotoCamera({getUserMedia:()=>new Promise(r=>permission=r)});
  const video={play:async()=>{},videoWidth:640,videoHeight:480};const pending=camera.start(video);camera.stop();permission(stream);
  assert.equal(await pending,false);assert.equal(stopped,1);
  const denied=new PhotoCamera({getUserMedia:async()=>{throw new Error('denied');}});await assert.rejects(denied.start(video));denied.stop();
  const retry=new PhotoCamera({getUserMedia:async()=>stream});await retry.start(video);
  const original=globalThis.document;globalThis.document={createElement:()=>({getContext:()=>({drawImage:()=>{}}),toDataURL:()=>{throw new Error('export');}})};
  try { assert.throws(()=>retry.capture(),e=>e.code==='importCameraFailed');assert.equal(stopped,2);assert.equal(video.srcObject,null); }
  finally {globalThis.document=original;}
});

test('default provider transport preserves the browser fetch receiver', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = function () { assert.equal(this,globalThis); return Promise.resolve(response({colours:challenge.colours})); };
  try {
    const model=new ImageModel({origins:['https://model.invalid'],challenge:async()=>challenge});
    model.connect({endpoint:'https://model.invalid/v1',model:'test'});await model.check();assert.equal(model.status.verified,true);model.disconnect();
  } finally {globalThis.fetch=previous;}
});

test("loopback HTTP requires consent and rejects credentials even with consent", () => {
  const origins = ["http://localhost:11434", "http://models.example"];
  const model = new ImageModel({ origins });
  const options = { endpoint: origins[0] + "/v1", model: "test" };
  assert.throws(() => model.connect(options));
  model.connect({ ...options, allowLocalHttp: true });
  assert.equal(model.status.configured, true);
  assert.throws(() => model.connect({ ...options, allowLocalHttp: true, apiKey: "test-key" }));
  assert.equal(model.status.configured, false);
  assert.throws(() => model.connect({ ...options, endpoint: origins[1], allowLocalHttp: true }));
});

test('fractional measures joined to units preserve quantities and unknown suffixes', () => {
  assert.equal(ingredient('1/2kg flour', packs).quantity, .5);
  assert.equal(ingredient('1/2cup flour', packs).name, 'flour');
  assert.deepEqual([ingredient('50 cl crème', packs), ingredient('2 etti di prosciutto', packs)].map(x => [x.name, x.quantity, x.unit]),
    [['crème', 500, 'MILLILITRE'], ['prosciutto', 200, 'GRAM']]);
  assert.equal(ingredient('1 1/2kg flour', packs).quantity, 1.5);
  assert.equal(ingredient('1/2kg flour', packs).unit, 'KILOGRAM');
  assert.ok(ingredient('1/0kg flour', packs).name.includes('1/0kg'));
  assert.ok(ingredient('1/2xyz flour', packs).name.includes('1/2xyz'));
});

test("review combines compatible units and retains incompatible source details", () => {
  const rice = ingredient("500 g rice, washed", packs);
  combineIngredient(rice, ingredient("1 kg rice, brown", packs));
  assert.equal(rice.quantity, 1500);
  assert.match(rice.note, /washed.*brown/);
  const milk = ingredient("1 l milk", packs);
  combineIngredient(milk, ingredient("250 ml milk", packs));
  assert.equal(milk.quantity, 1.25);
  assert.deepEqual(shortfall(ingredient("0.75 kg rice", packs), ingredient("500 g rice", packs)), { quantity: 250, unit: "GRAM" });
  assert.equal(shortfall(milk, rice), null);
  const kg = quantity => ({ quantity, unit: "KILOGRAM" });
  assert.equal(shortfall(kg(0.1 + 0.2), kg(0.3)), null);
  assert.equal(shortfall(kg(0.3001), kg(0.3)).unit, "GRAM");
  combineIngredient(rice, ingredient("1 pack rice", packs));
  assert.equal(rice.quantity, null);
  assert.equal(rice.note, "500 g rice, washed; 1 kg rice, brown; 1 pack rice");
});

test("mixed units keep repeated original lines in order", () => {
  const rice = ingredient("1 pack rice", packs);
  combineIngredient(rice, ingredient("1 pack rice", packs));
  combineIngredient(rice, ingredient("2 rice", packs));
  assert.equal(rice.note, "1 pack rice; 1 pack rice; 2 rice");
});

test("shared rows retain structured quantities and omit private details by default", () => {
  for (const locale of ["en", "es", "it", "fr", "de"]) for (const unit of ["PIECE", "PACK", "GRAM", "LITRE"]) {
    const dictionary = JSON.parse(readFileSync(new URL("../locales/" + locale + ".json", import.meta.url), "utf8"));
    const source = sharedLine({ name: "Rice", unit, quantity: 1.5, note: "secret" }, false, locale, key => dictionary[key]);
    const note = markdownDocument("# Market\n" + source + "\n☑ Eggs", packs);
    assert.deepEqual(note.entries.length, 1);
    const item = ingredient(note.entries[0], packs);
    assert.deepEqual([item.name, item.unit, item.quantity], ["Rice", unit, 1.5]);
    assert.doesNotMatch(source, /secret/);
  }
  assert.equal(ingredient("Eggs ×2", packs).quantity, 2);
  assert.equal(ingredient("2 chili peppers", packs).unit, "PIECE");
  assert.equal(ingredient("due chili di patate", packs).unit, "KILOGRAM");
  assert.equal(ingredient("deux litres d’eau", packs).name, "eau");
});

test("Android and browser shares agree on pieces, packs and decimal litres", () => {
  const fixtures = readFileSync(new URL("../../app/src/test/resources/share-roundtrip.txt", import.meta.url), "utf8").trim().split("\n");
  assert.equal(fixtures.length, 15);
  for (const line of fixtures) {
    const [locale, unit, name, phone, web] = line.split("|");
    const dictionary = JSON.parse(readFileSync(new URL("../locales/" + locale + ".json", import.meta.url), "utf8"));
    const quantity = unit === "LITRE" ? 1.5 : 2;
    assert.equal(sharedLine({ name, unit, quantity, note: "private" }, false, locale, key => dictionary[key]), web);
    const note = markdownDocument("# Market\n" + phone, packs);
    assert.equal(note.entries.length, 1);
    const item = ingredient(note.entries[0], packs);
    assert.deepEqual([item.name, item.unit, item.quantity], [name, unit, quantity]);
  }
});

test("a shared amount with three decimals is not read back as thousands", () => {
  for (const locale of ["en", "de"]) {
    const line = sharedLine({ name: "flour", unit: "GRAM", quantity: 1.125 }, false, locale, () => "g");
    assert.equal(ingredient(markdownDocument(line, packs).entries[0], packs).quantity, 1.125);
  }
});

test("standalone rules and a shopping list named Notes preserve open rows", () => {
  assert.deepEqual(markdownDocument("---\n\n- milk\n- flour", packs).entries, ["milk", "flour"]);
  assert.deepEqual(markdownDocument("# Notes\n- [ ] milk\n- [x] flour", packs).entries, ["milk"]);
  assert.equal(ingredient("milk (organic) powder", packs).name, "milk (organic) powder");
  assert.equal(ingredient("milk (organic) chocolate", packs).name, "milk (organic) chocolate");
});
