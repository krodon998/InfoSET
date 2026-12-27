#!/usr/bin/env python3
"""Small offline phone review. Copy untouched artifact frames; never invent a missing state."""
import argparse
import hashlib
import html
import json
from pathlib import Path
import shutil

BASE = "446b7a5fc782a018e943f498c582d274b4b643b9"
# The comparison retains the original PNG byte stream. No crops, artificial grading or mockups.
PICKS = [
    ("memory","sky-dark","星图里的星系","fresh-sky.png"),
    ("memory","sky-dark","进入同一张唱片","fresh-disc.png"),
    ("memory","sky-dark","手指转过的视角","fresh-orbit.png"),
    ("memory","sky-dark","唱片的歌词面","fresh-lyrics.png"),
    ("memory","archive-dark","曲目列表","dot-memory-02-queue.png"),
    ("memory","sky-dark","抵达原子","fresh-passage-arrival.png"),
    ("habitat","room-light","从栖所看工作室","fresh-habitat.png"),
    ("habitat","room-light","走近工作桌","fresh-desk.png"),
    ("habitat","room-dark","握住桌面时的视角","fresh-desk-orbit.png"),
    ("life","observatory-route-dark","从万象进入天象台","dot-life-observatory-route.png"),
    ("life","observatory-events-dark","蚀 · 光学仪器组件","fresh-observatory-Eclipse.png"),
    ("chat","checkpoint-dark","压缩检查点","dot-chat-checkpoint-parked.png"),
    ("chat","checkpoint-dark","打开存下的摘要","dot-chat-checkpoint-summary.png"),
    ("life","diary-dark","夜间的日记幕布","dot-life-06-diary-curtain.png"),
    ("life","diary-light","日间的日记幕布","dot-life-06-diary-curtain.png"),
    ("life","shelf-light","横向翻看书架","dot-life-01a-bookshelf-spine.png"),
    ("life","mail-dark","折好的信封 · 组件","InfoSET-Mail-envelope.png"),
    ("chat","chat-light","回到叙说","dot-chat-01-narration.png"),
    ("chat","chat-dark","长按一条消息","dot-chat-03-message-actions.png"),
]

def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()

def curate(root, out, head):
    out.mkdir(parents=True, exist_ok=True)
    manifest = []
    unavailable = []
    def record(variant,group,ident):
        folder = root / f"fresh-visual-{variant}-{group}" / ident
        file = folder / "证据.json"
        row = json.loads(file.read_text()) if file.is_file() else {}
        if row.get("variant") != variant or row.get("commit") != (BASE if variant=="before" else head):
            row = {}
        return folder,row
    def copy(variant,folder,name,digest):
        if not name or Path(name).name!=name or not (folder / name).is_file():
            return None
        src = folder / name
        observed = sha(src)
        if digest and observed != digest:
            raise ValueError(f"Hash mismatch: {folder.name}/{name}")
        rel = Path(variant) / folder.name / name
        target = out / rel
        target.parent.mkdir(exist_ok=True,parents=True)
        shutil.copyfile(src,target)
        return rel.as_posix(),observed
    def card(group,ident,label,filename,seq):
        parts=[f'<section><header><small>{seq:02d} / {len(PICKS):02d}</small><h2>{html.escape(label)}</h2></header><div class="pair">']
        for variant,title in (("before","原基线"),("after","美术候选")):
            folder,row=record(variant,group,ident)
            shots={s.get("expected"):s for s in row.get("images_done",[])}
            shot=shots.get(filename,{})
            known_duplicate=filename=="dot-chat-checkpoint-summary.png" and shot.get("sha256")==shots.get("dot-chat-checkpoint-parked.png",{}).get("sha256")
            # Real but rejected diagnostic frames belong in the full raw
            # bundle, not under a headline claiming the intended result.
            guarded=filename in ("dot-chat-checkpoint-summary.png","dot-chat-03-message-actions.png",
                                 "dot-life-01a-bookshelf-spine.png","dot-memory-02-queue.png")
            rejected=guarded and row.get("status")!="已采集，测试通过"
            f=None if known_duplicate or rejected else copy(variant,folder,shot.get("file"),shot.get("sha256"))
            if not f:
                msg=("与未打开的帧完全相同，不作展开证据" if known_duplicate and shot
                     else "此章证据未通过，诊断帧只在完整包" if rejected and shot else "未取得对应源的原图")
                unavailable.append(f'{variant}/{ident} · {label}：{msg}')
                parts.append(f'<figure><p>{msg}</p><figcaption>{title}</figcaption></figure>')
                continue
            rel,code=f
            img=html.escape(rel,quote=True)
            green=row.get("status")=="已采集，测试通过"
            level="组件" if row.get("level")=="component" else "实际入口"
            status=("章节通过" if green else "章节有红项，仅列已拍帧")
            parts.append(f'<figure><a href="{img}"><img loading="lazy" src="{img}" alt="{html.escape(label)}"></a><figcaption>{title} · {level}<br>{status}</figcaption></figure>')
            manifest.append(dict(kind="original-png",label=label,variant=variant,source_commit=row["commit"],chapter=ident,filename=filename,path=rel,sha256=code,chapter_status=row.get("status")))
        return "".join(parts)+"</div></section>"
    cards=[card(*p,i) for i,p in enumerate(PICKS,1)]
    films=[]
    for group,ident,title,anchor in (
        ("memory","sky-dark","从总图进入一张唱片","fresh-disc.png"),
        ("memory","sky-dark","亲手转动同一片星图","fresh-orbit.png"),
        ("memory","sky-dark","抵达记忆原文再返回","fresh-passage-arrival.png"),
        ("habitat","room-light","工作桌的手持视角","fresh-desk-orbit.png"),
    ):
        folder,row=record("after",group,ident)
        clips = [v for v in row.get("highlights",[]) if 0 < v.get("seconds",0) <= 20 and v.get("verified_frames",0)>1]
        original = next((v for v in clips if v.get("file") and v.get("source") and v.get("anchor")==anchor),None)
        f = copy("after",folder,original["file"],original.get("sha256")) if original else None
        if not f:
            unavailable.append(title+"：未取得经核对的20秒以内原生片段。")
            continue
        rel,code=f
        url=html.escape(rel,quote=True)
        films.append(f'<article><h3>{title}</h3><video controls playsinline preload="metadata" src="{url}"></video><p>{original["seconds"]:.1f} 秒 · 无声 · 源时间戳校验</p></article>')
        manifest.append(dict(kind="verified-native-segment",label=title,variant="after",source_commit=head,chapter=ident,path=rel,sha256=code,source=original,chapter_status=row.get("status")))
    (out/"evidence.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding="utf-8")
    omissions="".join("<li>"+html.escape(item)+"</li>" for item in unavailable) or "<li>所选材料均已取得；全范围以完整取证包为准。</li>"
    doc=f'''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>InfoSET · 寻访现场</title>
<style>*{{box-sizing:border-box}}body{{margin:0;background:#0c111a;color:#e4e8ef;font:15px/1.65 system-ui,sans-serif}}main{{max-width:790px;margin:auto;padding:30px clamp(12px,4vw,35px) 80px}}h1{{font:450 clamp(32px,7vw,58px)/1.2 Georgia,serif;letter-spacing:.02em;margin:13px 0}}header{{display:flex;align-items:baseline;gap:15px}}small,.k{{font:12px/1.3 monospace;letter-spacing:.09em;color:#bab0a0}}h2{{font-weight:450;font-size:22px}}p,figcaption,li{{color:#b5becb}}figure{{margin:0;min-width:0}}img,video{{width:100%;display:block;border-radius:6px}}a{{color:#c0d8fd}}section{{border-top:1px solid #3a414c;padding:16px 0 25px}}.pair,.films{{display:grid;grid-template-columns:1fr 1fr;gap:clamp(6px,2vw,18px)}}figcaption{{font-size:12px;margin-top:6px}}code{{font-size:11px;overflow-wrap:anywhere}}.notes{{border-left:2px solid #958c78;padding-left:12px}}@media(min-width:650px){{.pair img,video{{max-height:530px;object-fit:contain;background:#131923}}}}</style><main>
<p class="k">INFOSET / NATIVE FIELD NOTES</p><h1>寻访现场</h1><p>一眼看改前与改后。点原图可放大；短片仅取连续录制的真实操作，未加速或拼接。</p>
<p class="notes">Android API 35 模拟器，合成内容，不是 vivo 真机、性能测试或发行包。组件图与实际入口分开标注；单张图不能证明动画。系统浅色时，星图仍保留产品自身的深色观测舱。未改源或失败材料不会拿示意图替代。</p>
<div class="films">{"".join(films)}</div>{"".join(cards)}<h2>所选材料核对</h2><ul>{omissions}</ul><p>基线 <code>{BASE}</code><br>美术 <code>{html.escape(head)}</code><br><a href="evidence.json">原始帧哈希与章节结果</a></p></main></html>'''
    (out/"index.html").write_text(doc,encoding="utf-8")
    print(f'{len(manifest)} verified files; {len(unavailable)} selected omissions (not a CI acceptance gate)')

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--root",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--revision",required=True)
    a=p.parse_args()
    curate(a.root,a.out,a.revision)
