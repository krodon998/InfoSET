"""1250: actual synthetic Android entry-point captures, only changed screens."""
import importlib.util
import json
import os
from pathlib import Path
import sys

loader = importlib.util.spec_from_file_location("walk", Path(__file__).with_name("capture-dot-walkthrough.py"))
walk = importlib.util.module_from_spec(loader)
loader.loader.exec_module(walk)
walk.BASE = "bc845ef7635e598a2be9b82c7e67007b7996576b"
PREFIX = "me.rerere.rikkahub.ui.software."
def entry(id, group, method, title, labels, clip=None):
    return dict(id=id, group=group, title=title, level="route", method=PREFIX+method,
                entry=title, note="实际 Android 合成数据，无外部服务调用；真机反馈作为改前参考。",
                ids=id, images={k+".png": v for k,v in labels.items()}, optional={},
                clip=clip, record=bool(clip))
CHAPTERS = [
    entry("32-workbench","memory","DotPreviewMemoryJourneyTest#v1250Workbench","V78–V79 决策与星系计数",{
      "dot-memory-v79-list":"V79-当前成员列表",
      "dot-memory-v79-detail":"V79-详情实际复核状态",
      "dot-memory-v79-membership-changed":"V79-成员变化",
      "dot-memory-v78-decision":"V78-决策设置"}),
    entry("33-overview","memory","DotPreviewMemoryJourneyTest#v1250OverviewSwipe","V80 总星图横向旋转",{
      "dot-memory-v80-opening":"V80-默认镜头",
      "dot-memory-v80-horizontal":"V80-横划后",
      "dot-memory-v80-return":"V80-进退后"}, "dot-memory-v80-horizontal"),
    entry("34-record","memory","DotPreviewMemoryJourneyTest#v1250RecordType","V81 单星系比例",{
      "dot-memory-v81-record":"V81-唱片",
      "dot-memory-v81-lyrics":"V81-歌词"}),
    entry("28-compact","memory","DotPreviewMemoryJourneyTest#v1250RecordType","V81 小屏与大字号",{
      "dot-memory-v81-record":"V81-小屏唱片",
      "dot-memory-v81-lyrics":"V81-小屏歌词"}),
    entry("35-secretary","settings","V1250SecretaryJourneyTest#secretaryPresetThroughActualUserEntry","V82 秘书预设",{
      "v1250-82-secretary-01-default":"V82-默认真实预设",
      "v1250-82-secretary-02-named":"V82-命名选择持久化",
      "v1250-82-secretary-03-restored":"V82-恢复默认"}),
    entry("36-mcp","settings","SoftwareVisualSettingsTest#mcpFailureHasRedactedConnectionReceipt","V83 MCP 安全诊断",{
      "atlas-v83-mcp-row":"V83-失败行",
      "atlas-v83-mcp-receipt":"V83-连接回执"})
]
def index(root):
    out, bad = [], False
    for ch in CHAPTERS:
        matches = list(root.rglob(ch["id"]+"/证据.json"))
        if len(matches)!=1:
            out.append(ch["title"]+"：未取得唯一证据")
            bad=True
            continue
        p=matches[0]
        detail=json.loads(p.read_text(encoding="utf-8"))
        valid=(detail.get("status")=="已采集，测试通过"
               and detail.get("commit")==os.environ.get("GITHUB_SHA")
               and all(not i.get("missing") for i in detail.get("images_done", []))
               and len(detail.get("images_done", []))==len(ch["images"])
               and (not ch["record"] or bool(detail.get("videos"))))
        out.append(ch["title"]+"："+("通过" if valid else "缺项/失败")+" — "+str(p.relative_to(root)))
        bad|=not valid
    (root/"index.txt").write_text("\n".join(out)+"\n",encoding="utf-8")
    print("\n".join(out))
    return not bad
if __name__=="__main__":
    if sys.argv[1]=="index":
        sys.exit(0 if index(Path(sys.argv[2])) else 1)
    os.environ["ATLAS_VARIANT"]="after"
    os.environ["ATLAS_SOURCE"]=os.environ["GITHUB_SHA"]
    walk.SPEC["chapters"]=CHAPTERS
    walk.write_index=lambda *_: None
    walk.main()
