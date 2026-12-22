// Lists every Arabic-only cell of the Qaida for recording. Run after the book text changes, with the web app served:
//   node tools/qaida-voice/arabic.js http://localhost:8000/   (needs playwright)
// New cells are only added at the end: a cell's place in the list is the number its recording is saved under (bn/5000 + place).
const fs=require('fs'), P=__dirname+'/../../web-qaida/audio/arabic.json', {chromium}=require('playwright');
(async()=>{ const b=await chromium.launch(), p=await b.newPage(); await p.goto(process.argv[2]); await p.waitForSelector('.lc[data-open]');
  const found=await p.evaluate(()=>[...document.querySelectorAll('.lc[data-open]')].map(x=>x.dataset.open).flatMap(id=>{ lesson(id); return arCells(document.querySelector('#app .paper')).map(c=>c[1]); }));
  const old=fs.existsSync(P)?JSON.parse(fs.readFileSync(P)):[], all=[...new Set([...old,...found])]; if(all.length>4999) throw new Error('too many cells');
  fs.writeFileSync(P,JSON.stringify(all)); console.log(old.length,'->',all.length); await b.close(); })();
