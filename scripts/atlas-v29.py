"""Real-device capture adapter. Only pair shots pulled by the existing Android recorder."""
import html
import importlib.util
import json
import os
from pathlib import Path
import sys
import time

loader = importlib.util.spec_from_file_location('walk', Path(__file__).with_name('capture-dot-walkthrough.py'))
walk = importlib.util.module_from_spec(loader)
loader.loader.exec_module(walk)
BASE = 'f07dfe1ea28c1f88cd0e5ce18c625954148e9d49'
walk.BASE = BASE
source = {item['id'][:2]: item for item in walk.SPEC['chapters']}
for name, group, title, method in [
    ('28-compact', 'memory', '紧凑档案与星图', 'MemoryUniverseP8ComposeTest#compactArchiveAndSkyShareOneSwitchAndSearchIsStillReachable'),
    ('11-notice', 'life', '深浅色、撤销与连续轻提示', 'AtlasNoticeJourneyTest#contrastAndQueue'),
]:
    source[name[:2]] = dict(id=name, group=group, title=title, level='component',
                            method='me.rerere.rikkahub.ui.software.' + method,
                            entry='生产组件直接运行', note='合成数据，仅测组件。', ids=name[:2])
# Number, chapter, subject, common frames, added frames. Never borrow the other version's images.
rows = [
    ('01','01','独立星系','dot-memory-02-galaxy',''),
    ('02','01','总档案光弧','dot-memory-03-galaxy-archive',''),
    ('03','02','原子档案','dot-memory-14-atom-archive',''),
    ('04','02','星系列表','dot-memory-15-galaxy-workbench',''),
    ('05','02','决策处理 · 关闭与启用','dot-memory-17-decisions dot-memory-17-ready',''),
    ('06','05','叙说设置目录','dot-chat-07-settings-folder',''),
    ('07','05','压缩参数','dot-chat-08-compression','dot-chat-08-compression-zero'),
    ('08','05','保活说明','dot-chat-11-cache-settings','dot-chat-11-cache-info'),
    ('09','08','官方处理档位','dot-chat-20-flex-default dot-chat-21-flex-selected','dot-chat-20-flex-info'),
    ('10','14','折角分类弹窗','dot-life-12-shelf-group-menu',''),
    ('11','14','书架轻提示','dot-life-15-shelf-notice',''),
    ('11','11','深浅色与撤销','atlas-notice-day atlas-notice-night',''),
    ('12','14','同源书架与分类','dot-life-13-shelf-own-groups dot-life-13-shelf-classify dot-life-14-shelf-partner-group',''),
    ('13','16','写信','InfoSET-Mail-write',''),
    ('14','16','装信封','InfoSET-Mail-envelope',''),
    ('15','17','上下文预设','dot-settings-context_workbench',''),
    ('16','19','月历','dot-settings-calendar',''),
    ('17','19','完成与重新打开','dot-settings-todo-created dot-settings-todo-completed dot-settings-todo-reopened',''),
    ('18','20','栖所设置','dot-habitat-04-settings','dot-habitat-04-folders'),
    ('19','03','原子设置','dot-memory-23-atom-settings',''),
    ('20','03','星系设置','dot-memory-23-galaxy-settings',''),
    ('21','03','总账本接入','dot-memory-23-decision-settings','dot-memory-23-confirm'),
    ('22','17','上下文操作','dot-settings-context_workbench','dot-settings-context-guide dot-settings-context-force'),
    ('23','18','存储分类','dot-settings-storage',''),
    ('24','19','日程编辑','dot-settings-todo-edit',''),
    ('25','20','工作室与收藏室','dot-habitat-01-atelier dot-habitat-02-collection','dot-habitat-01-desk'),
    ('26','20','机房门','dot-habitat-03-machine',''),
    ('27','21','主时间线与费用授权','cache-detail cache-confirm cache-cancelled',''),
    ('28','01','真实路由与切换','dot-memory-01-overview',''),
    ('28','28','大字紧凑组件','atlas-compact-archive atlas-compact-sky',''),
    ('29','01','引力透镜与决策档案','dot-memory-02-galaxy','dot-memory-02-orbit dot-memory-02-decision'),
    ('30','06','模型与提示词 · 三等分与任务搜索','dot-chat-14-agent-context dot-chat-14-agent-task-prompts','dot-chat-14-agent-task-search dot-chat-14-agent-extensions'),
    ('31','03','记忆费用卡片与即存预算','dot-memory-21-base','dot-memory-21-base-budget'),
    ('31','08','供应商模型人民币预算单价','','dot-chat-21-memory-price'),
    ('32','03','工作台普通文件夹进入与返回','dot-memory-20-settings dot-memory-22-processing-settings dot-memory-23-atom-settings',''),
    ('32','20','栖所普通文件夹进入与返回','dot-habitat-04-settings','dot-habitat-04-folders'),
    ('32','06','Agent模型候选页进入与返回','dot-chat-14-agent-context','dot-chat-14-agent-model-pool'),
]
assert {int(r[0]) for r in rows} == set(range(1,33))

def chapters(variant):
    selected = {}
    for number, key, title, common, extra in rows:
        spec = selected.setdefault(key, dict(source[key], images={}, optional={}, ids=''))
        spec['ids'] += ' V' + number
        for name in (common + (' ' + extra if variant == 'after' else '')).split():
            spec['images'].setdefault(name + '.png', 'V' + number + '-' + title + '-' + name)
    return list(selected.values())

_original_capture = walk.capture


def capture_with_startup_retry(chapter, root, revision):
    result = _original_capture(chapter, root, revision)
    if os.environ.get('ATLAS_VARIANT') != 'before' or chapter['id'] not in ('05-compression', '21-cache-consent') or result.get('test_passed'):
        return result
    out = root / chapter['id']
    raw = (out / '真实测试记录.txt').read_text(encoding='utf-8')
    diag = out / '失败诊断.txt'
    diagnostic = diag.read_text(encoding='utf-8') if diag.is_file() else ''
    startup_crash = chapter['id'] == '05-compression' and 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' in raw and any(
        'com.infoset.app.debug' in line and 'timeout publishing content providers' in line
        for line in diagnostic.splitlines()
    )
    # Only the two observed navigation timeout stacks, with their preceding
    # required scene evidence, qualify for launcher recovery. Not a general
    # assertion retry, and never an after-side retry.
    route_stack, required = {
        '05-compression': ('DotPreviewChatJourneyTest.kt:210', {'dot-chat-07-settings-folder.png', 'dot-chat-08-compression.png'}),
        '21-cache-consent': ('ChatTimelineJourneyTest.kt:187', {'cache-detail.png', 'cache-confirm.png', 'cache-cancelled.png'}),
    }[chapter['id']]
    captured = {shot['expected'] for shot in result.get('images_done', []) if shot.get('file')}
    launcher_anr = 'ComposeTimeoutException' in raw and route_stack in raw and required <= captured and any(
        'am_anr' in line and 'com.android.launcher3' in line and 'Input dispatching timed out' in line
        for line in diagnostic.splitlines()
    )
    if not startup_crash and not launcher_anr:
        return result
    reason = 'OS startup timeout publishing content providers' if startup_crash else 'OS Quickstep launcher ANR interrupted hardware Back'
    if launcher_anr:
        # The stock launcher is unrelated to InfoSET and may leave its modal
        # over subsequent instrumentation. The recorder has already checked
        # GITHUB_ACTIONS + a single synthetic emulator in fixture_only().
        # Stop only that test-emulator launcher package, then check the modal.
        walk.adb('shell', 'am', 'force-stop', 'com.android.launcher3')
        for _ in range(10):
            windows = walk.adb('shell', 'dumpsys', 'window', 'windows').stdout
            if not any(('application not responding' in line.lower() or 'quickstep isn' in line.lower())
                       for line in windows.splitlines()):
                break
            time.sleep(1)
        else:
            print(chapter['id'], '系统 ANR 弹窗未消失，不补拍', flush=True)
            return result
    first = root / (chapter['id'] + '-infra-attempt-1')
    out.rename(first)
    print(chapter['id'], reason, '；保留首次失败证据，重新执行一次', flush=True)
    retried = _original_capture(chapter, root, revision)
    retried['retry'] = {'reason': reason, 'attempt': 2,
                        'prior_attempt': '../' + first.name + '/证据.json',
                        'prior_evidence_sha256': walk.sha256(first / '证据.json')}
    (out / '证据.json').write_text(json.dumps(retried, ensure_ascii=False, indent=2), encoding='utf-8')
    return retried


def compare(root):
    esc = html.escape
    cards = []
    toc = []
    records = {}
    bad = []
    for variant in ('before','after'):
        for ch in chapters(variant):
            evidence = root / ('atlas-scenes-' + variant + '-' + ch['group']) / ch['id'] / '证据.json'
            record = json.loads(evidence.read_text()) if evidence.exists() else {}
            prefix = evidence.parent.relative_to(root).as_posix() + '/'
            sha = BASE if variant == 'before' else os.environ.get('GITHUB_SHA')
            if record.get('commit') != sha or not sha:
                record = {}
            if record.get('status') != '已采集，测试通过':
                bad.append(variant + '-' + ch['id'])
            records[variant, ch['id']] = (record, prefix)
    for number, key, title, common, extra in rows:
        ident = 'V' + number + '-' + key
        toc.append(f'<a href="#{ident}">V{number} {title}</a>')
        cards.append(f'<section id="{ident}"><h2>V{number}　{title}</h2><div class="pair">')
        for variant, label in [('before','改前'),('after','改后')]:
            ch = source[key]
            rec, prefix = records[variant, ch['id']]
            status = esc(rec.get('status','未取得对应源码的证据'))
            cards.append(f'<article><h3>{label}　{status}</h3>')
            cards.append('<p>' + ('完整应用路径' if ch['level'] == 'route' else '生产组件直入') + '</p>')
            if rec:
                cards.append(f'<a href="{prefix}证据.json">来源与哈希</a> · <a href="{prefix}真实测试记录.txt">测试记录</a>')
                retry = rec.get('retry', {})
                prior = retry.get('prior_attempt')
                if prior:
                    cards.append(f'<p>首次系统故障后仅补拍一次 · <a href="{esc(prefix + prior)}">首次失败证据</a></p>')
            for i, clip in enumerate(rec.get('videos', []),1):
                url = esc(prefix + clip['file'])
                cards.append(f'<a href="{url}">第 {i} 段实录 ↗</a>')
            photos = {s['expected']: s for s in rec.get('images_done', [])}
            for name in (common + (' ' + extra if variant == 'after' else '')).split():
                shot = photos.get(name + '.png', {})
                if not shot.get('file') or not (root / prefix / shot['file']).is_file():
                    cards.append(f'<p class="bad">缺帧 · {name}</p>')
                    bad.append(variant + '-' + name)
                    continue
                link = esc(prefix + shot['file'])
                cards.append(f'<a href="{link}"><img loading="lazy" alt="{name}" src="{link}"></a><small>{name}</small>')
            cards.append('</article>')
        cards.append('</div></section>')
    head = """<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>InfoSET · V01–V32</title><style>body{background:#0d1321;color:#e5e9f4;font:16px/1.65 system-ui;margin:auto;max-width:960px;padding:24px}
nav{display:flex;flex-wrap:wrap}a{color:#96ccff;display:inline-block;margin:4px 10px 4px 0}img{width:100%;max-width:420px;border-radius:14px}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:16px}article{min-width:0}section{margin-top:42px;border-top:1px solid #344055}
small,code{display:block;overflow-wrap:anywhere;color:#adc1dc}.bad{color:#ffac97}</style><h1>InfoSET　V01–V32</h1>
<p>Android 35 · Pixel 6 AVD · x86_64 · 720×1560 · 280 dpi · 软件渲染。合成数据，共用测试脚本。模拟器离线，无模型推理、付费预热、真实同步或签名发行。星图使用同一初始视角与同一组样例内容，数据库自动分配的原子 ID、时间与动态相位会变化。组件直入另标。真机触感、帧率与不同厂商的光学效果未验。</p>"""
    head += '<code>改前 ' + BASE + '</code><code>改后 ' + esc(os.environ.get('GITHUB_SHA','未标识')) + '</code>'
    if bad:
        head += '<p class="bad">缺项或待复核　' + esc('，'.join(bad)) + '</p>'
    root.mkdir(parents=True, exist_ok=True)
    (root/'index.html').write_text(head+'<nav>'+''.join(toc)+'</nav>'+''.join(cards)+'</html>',encoding='utf-8')
    return not bad

if __name__ == '__main__':
    if sys.argv[1] == 'index':
        sys.exit(0 if compare(Path(sys.argv[2])) else 1)
    variant = os.environ['ATLAS_VARIANT']
    assert variant in ('before','after')
    os.environ['ATLAS_SOURCE'] = BASE if variant == 'before' else os.environ['GITHUB_SHA']
    walk.SPEC['chapters'] = chapters(variant)
    # The shared recorder's generic per-group HTML points at another preview.
    # Only publish the matching comparison index here.
    walk.write_index = lambda *_: None
    walk.capture = capture_with_startup_retry
    walk.main()
