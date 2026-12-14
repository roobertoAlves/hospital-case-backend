const zlib=require('zlib'),fs=require('fs');
function crc32(b){let c,t=[];for(let n=0;n<256;n++){c=n;for(let k=0;k<8;k++)c=c&1?0xedb88320^(c>>>1):c>>>1;t[n]=c>>>0}let r=0xffffffff;for(const x of b)r=t[(r^x)&255]^(r>>>8);return (r^0xffffffff)>>>0}
function chunk(type,data){const l=Buffer.alloc(4);l.writeUInt32BE(data.length);const td=Buffer.concat([Buffer.from(type),data]);const c=Buffer.alloc(4);c.writeUInt32BE(crc32(td));return Buffer.concat([l,td,c])}
const W=200,H=220,raw=Buffer.alloc((W+1)*H);
for(let y=0;y<H;y++){raw[y*(W+1)]=0;for(let x=0;x<W;x++){
 let v=18; const cx=x-W/2, cy=y-H/2;
 const body=(cx*cx)/(88*88)+(cy*cy)/(105*105); if(body<1) v=70;
 for(const s of [-1,1]){const lx=cx-s*42, ly=cy+5; const lung=(lx*lx)/(34*34)+(ly*ly)/(70*70); if(lung<1) v=28+Math.round(10*lung);}
 if(Math.abs(cx)<9 && cy>-100 && cy<95) v=200; // coluna
 for(let r=0;r<7;r++){const yy=-70+r*20; const d=Math.abs(cy-yy-Math.abs(cx)*0.25); if(d<2.2 && Math.abs(cx)<80 && Math.abs(cx)>10) v=Math.max(v,150);}
 const hx=cx+14, hy=cy-30; if((hx*hx)/(28*28)+(hy*hy)/(34*34)<1 && cx<10) v=Math.max(v,110);
 raw[y*(W+1)+1+x]=Math.min(255,v+((x*7+y*13)%9));
}}
const ihdr=Buffer.alloc(13);ihdr.writeUInt32BE(W,0);ihdr.writeUInt32BE(H,4);ihdr[8]=8;ihdr[9]=0;
const png=Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('IHDR',ihdr),chunk('IDAT',zlib.deflateSync(raw,{level:9})),chunk('IEND',Buffer.alloc(0))]);
fs.writeFileSync('rx-torax-demo.png',png);
function pdf(lines){const content='BT /F1 12 Tf 50 780 Td 16 TL '+lines.map(l=>'('+l.replace(/[()]/g,'')+') Tj T*').join(' ')+' ET';
 const objs=['<< /Type /Catalog /Pages 2 0 R >>','<< /Type /Pages /Kids [3 0 R] /Count 1 >>','<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>','<< /Length '+content.length+' >>\nstream\n'+content+'\nendstream','<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>'];
 let out='%PDF-1.4\n',off=[];objs.forEach((o,i)=>{off.push(out.length);out+=(i+1)+' 0 obj\n'+o+'\nendobj\n'});
 const x=out.length;out+='xref\n0 '+(objs.length+1)+'\n0000000000 65535 f \n'+off.map(o=>String(o).padStart(10,'0')+' 00000 n \n').join('')+'trailer\n<< /Size '+(objs.length+1)+' /Root 1 0 R >>\nstartxref\n'+x+'\n%%EOF\n';return Buffer.from(out,'latin1')}
fs.writeFileSync('hemograma-demo.pdf',pdf(['Asklep - Laboratorio de Analises Clinicas','DADOS FICTICIOS PARA DEMONSTRACAO','','Paciente: Ana Beatriz Souza','Exame: Hemograma completo','','Hemacias ........ 4,6 milhoes/mm3  (ref. 4,0 a 5,4)','Hemoglobina ..... 13,4 g/dL         (ref. 12,0 a 16,0)','Hematocrito ..... 40 %              (ref. 36 a 48)','Leucocitos ...... 7.200 /mm3        (ref. 4.000 a 11.000)','Plaquetas ....... 245.000 /mm3      (ref. 150.000 a 450.000)','','Conclusao: hemograma dentro dos valores de referencia.']));
console.log(png.length, fs.statSync('hemograma-demo.pdf').size);
