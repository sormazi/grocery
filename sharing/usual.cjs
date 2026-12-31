// Turns an export of sharing.usual into the list inside the Android app. In the SQL editor:
//   select json_agg(u) from (select product,days,people from sharing.usual order by product) u;
// Save the answer as a file and run: node sharing/usual.cjs answer.json
// Read the change before a release. A phone uses these numbers until it knows its owner.
const fs=require('fs')
const path=require('path')
const app=path.join(__dirname,'../Android/app/src/main/res/raw')
const target=path.join(app,'usual.txt')
const header='# How many days usually pass between two purchases. Made by sharing/usual.cjs. Empty until enough people share.\n'

function usual(rows,products) {
 const known=new Set(products.split('\n').filter(line=>line.trim() && !line.startsWith('#')).flatMap(line=>line.slice(line.indexOf(':')+1).split(',').map(name=>name.trim())))
 for (const {product,days,people} of rows) {
  if (!known.has(product)) throw new Error('not in products.txt: '+product)
  if (!Number.isInteger(days) || days<7 || days>42) throw new Error('days out of range: '+product)
  if (!(people>=20)) throw new Error('too few people: '+product)
 }
 return header+[...rows].sort((a,b)=>a.product<b.product?-1:1).map(row=>`${row.product}: ${row.days}\n`).join('')
}
module.exports={usual,header}
if (require.main===module) fs.writeFileSync(target,usual(JSON.parse(fs.readFileSync(process.argv[2],'utf8')) ?? [],fs.readFileSync(path.join(app,'products.txt'),'utf8')))
