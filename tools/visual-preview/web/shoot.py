# Deterministic frame capture for the converter opening. Virtual clock drives rAF.
import asyncio, sys, json, subprocess, time
from playwright.async_api import async_playwright
import os
ROOT=os.path.join(os.path.dirname(os.path.abspath(__file__)),'../../../app/src/main/assets/converter')
INIT='''
(()=>{let now=0;const q=[];window.__vt=()=>now;const rr=window.requestAnimationFrame.bind(window);window.__sync=()=>new Promise(r=>rr(()=>rr(r)));
performance.now=()=>now;
window.requestAnimationFrame=(f)=>{q.push(f);return q.length};
window.cancelAnimationFrame=()=>{};
window.__step=(ms,dt)=>{dt=dt||16.67;const end=now+ms;while(now<end){now=Math.min(end,now+dt);const fs=q.splice(0);for(const f of fs)f(now);}return now};
})();
'''
async def run(plan, out, query, w=390, h=844, dpr=1):
    srv=subprocess.Popen(['python3','-m','http.server','8765','-d',ROOT],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    time.sleep(0.8)
    try:
      async with async_playwright() as p:
        b=await p.chromium.launch(args=['--enable-unsafe-swiftshader','--ignore-gpu-blocklist'])
        pg=await b.new_page(viewport={'width':w,'height':h},device_scale_factor=dpr,has_touch=True)
        logs=[]
        pg.on('console',lambda m: logs.append(m.text)); pg.on('pageerror',lambda e: logs.append('ERR '+str(e)))
        await pg.add_init_script(INIT)
        await pg.goto('http://127.0.0.1:8765/index.html?'+query)
        await pg.wait_for_timeout(2500)
        for step in plan:
            kind=step[0]
            if kind=='step':
                dt=step[2] if len(step)>2 else 33; left=step[1]
                while left>0:
                    d=min(dt,left); left-=d
                    await pg.evaluate(f'__step({d},{d})'); await pg.evaluate('__sync()')
            elif kind=='key': await pg.keyboard.press(step[1])
            elif kind=='js': await pg.evaluate(step[1])
            elif kind=='wait': await pg.wait_for_timeout(step[1])
            elif kind=='shot':
                import base64
                data=await pg.evaluate("document.querySelector('canvas').toDataURL('image/png')")
                open(f'{out}/{step[1]}.png','wb').write(base64.b64decode(data.split(',')[1]))
        print('\\n'.join(logs[:40]))
        await b.close()
    finally: srv.kill()
if __name__=='__main__':
    plan=json.loads(open(sys.argv[1]).read()); asyncio.run(run(plan, sys.argv[2], sys.argv[3] if len(sys.argv)>3 else ''))
