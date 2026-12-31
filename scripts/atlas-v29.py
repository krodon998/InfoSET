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
BASE = os.environ.get('ATLAS_BASE', 'dd56f22e109eb8786d48554321e4447663c3f5f7')
walk.BASE = BASE
source = {item['id'][:2]: item for item in walk.SPEC['chapters']}
for name, group, title, method in [
    ('28-compact', 'memory', '紧凑档案与星图', 'DotPreviewMemoryJourneyTest#compactScreens'),
    ('11-notice', 'life', '深浅色、撤销与连续轻提示', 'AtlasNoticeJourneyTest#contrastAndQueue'),
    ('29-atom-gesture', 'memory', '手势导航的原子多选安全区', 'DotPreviewMemoryJourneyTest#processingFolders'),
    ('30-habitat-flight', 'settings', '实际栖所、活动入口与双向桌面镜头', 'V1249HabitatAndSpineTest#actualHabitatDeskFlight'),
    ('31-spines', 'life', '实际书脊、选择、阅读与返回', 'V1249HabitatAndSpineTest#actualBookshelfSpines'),
]:
    source[name[:2]] = dict(id=name, group=group, title=title, level='component',
                            method='me.rerere.rikkahub.ui.software.' + method,
                            entry='生产组件直接运行', note='合成数据，仅测组件。', ids=name[:2])
source['28'].update(level='route', entry='记忆之宇', note='320dp、系统字号 200%，真实总星图与档案路由。')
source['29'].update(level='route', entry='记忆之宇 → 工作台 → 原子档案', note='实际 Android 手势导航模式；以系统 WindowInsets 校验动作区。', nav_mode='gestural')
source['30'].update(level='route', entry='底栏栖所 → 活动统计 → 桌面 → 返回及实际待办', note='本地合成数据，采纳的工作室与统一镜头。')
source['31'].update(level='route', entry='万象 → 书架 → 书脊 → 选书/阅读/返回', note='本地合成的实体书籍。')
rows = [
    ('33','01','唱片、歌词、总星图、总档案与星系切换','dot-memory-02-galaxy dot-memory-02-lyrics dot-memory-01-overview dot-memory-03-folded dot-memory-02-queue dot-memory-02-expanded',''),
    ('34','02','原子档案','dot-memory-14-atom-archive','dot-memory-14-search'),
    ('35','02','决策与计数','dot-memory-17-ready dot-memory-17-decisions',''),
    ('36','03','星系与账本设置','dot-memory-23-galaxy-settings dot-memory-23-decision-settings',''),
    ('37','28','大字紧凑路由','dot-memory-compact-archive dot-memory-compact-sky',''),
    ('38','01','立体星系与支点','dot-memory-02-orbit',''),
    ('39','01','唱片无档案入口','dot-memory-02-galaxy',''),
    ('40','21','缓存授权','cache-detail cache-confirm cache-cancelled','cache-continuous'),
    ('41','06','提示词分段','dot-chat-14-agent-context dot-chat-14-agent-task-prompts',''),
    ('42','08','记忆预算单价','dot-chat-21-memory-price','dot-chat-21-price-info'),
    ('43','06','候选模型','dot-chat-14-agent-model-pool','dot-chat-14-pool-search dot-chat-14-pool-reset'),
    ('44','14','分类编辑','dot-life-12-shelf-group-menu',''),
    ('45','14','共享分类','dot-life-13-shelf-own-groups dot-life-13-shelf-classify dot-life-14-shelf-partner-group',''),
    ('46','14','分类反馈','dot-life-15-shelf-notice',''),
    ('46','11','轻提示与撤销','atlas-notice-day atlas-notice-night',''),
    ('47','16','装信封','InfoSET-Mail-envelope',''),
    ('48','17','预设与作用域','dot-settings-context_workbench dot-settings-context-guide dot-settings-context-scrolled','dot-settings-context-default'),
    ('49','19','日程分组','dot-settings-todo-created dot-settings-todo-completed dot-settings-todo-reopened',''),
    ('50','17','重装确认','dot-settings-context-force',''),
    ('51','19','删除与恢复','dot-settings-todo-edit','dot-settings-todo-trash'),
    ('52','20','栖所','dot-habitat-01-atelier dot-habitat-01-desk dot-habitat-01-desk-orbit dot-habitat-02-collection',''),
    ('53','22','叙说 · 气泡行动回执','dot-chat-53-closed dot-chat-53-success dot-chat-53-held dot-chat-53-failed-secretary',''),
    ('53','23','进行中 · 生产组件','dot-chat-53-running-day dot-chat-53-running-night-large',''),
]
assert {int(r[0]) for r in rows} == set(range(33,54))
receipts_only = os.environ.get('ATLAS_RECEIPTS_ONLY') == '1'
if receipts_only:
    rows = [r for r in rows if r[0] == '53']
followup = os.environ.get('ATLAS_FOLLOWUP') == '1'
if followup:
    rows = [
        ('54','17','共用编排','dot-settings-context_workbench dot-settings-context-guide dot-settings-context-default dot-settings-context-scrolled',''),
        ('54','06','Agent 编排','dot-chat-14-agent-context',''),
        ('55','01','小唱片','dot-memory-02-lyrics',''),
        ('56','01','星系支点、标题','dot-memory-02-galaxy dot-memory-02-orbit',''),
        ('57','01','列表半屏','dot-memory-02-queue dot-memory-02-expanded',''),
        ('58','02','原子多选','dot-memory-14-atom-archive dot-memory-14-selected-all dot-memory-14-selection-cleared',''),
        ('59','21','持续缓存时长','cache-detail cache-confirm cache-continuous',''),
        ('60','06','候选搜索','dot-chat-14-pool-search',''),
        ('61','06','默认模型候选','dot-chat-14-pool-reset',''),
        ('62','14','共享书架','dot-life-13-shelf-own-groups dot-life-13-shelf-classify dot-life-14-shelf-partner-group',''),
        ('63','11','轻提示及撤销','atlas-notice-day atlas-notice-night',''),
        ('64','16','装信封','InfoSET-Mail-envelope',''),
        ('65','19','日程及待办删除','dot-settings-todo-edit dot-settings-todo-trash dot-settings-calendar-delete-present dot-settings-calendar-delete-absent',''),
    ]


v1249 = os.environ.get('ATLAS_1249') == '1'
if v1249:
    rows = [
        ('66','22','展开行动基线','dot-chat-53-success',''),
        ('67','01','正面小唱片','dot-memory-02-lyrics',''),
        ('68','01','空间唱臂','dot-memory-02-galaxy dot-memory-02-orbit',''),
        ('69','01','星系列表统一边距','dot-memory-02-queue dot-memory-02-expanded',''),
        ('70','02','三键导航安全区','dot-memory-14-selected-all',''),
        ('70','29','手势导航安全区','dot-memory-14-selected-all',''),
        ('71','21','缓存时长按钮','cache-continuous',''),
        ('72','06','全宽候选搜索','dot-chat-14-pool-search','dot-chat-14-pool-search-filtered'),
        ('72','02','原子档案全宽搜索','dot-memory-14-search',''),
        ('73','14','隐的唯一文件夹体系','dot-life-13-shelf-own-groups dot-life-13-shelf-classify dot-life-14-shelf-partner-group',''),
        ('74','11','深色提示关闭','atlas-notice-night',''),
        ('75','30','工作室与全部痕迹','v1249-75-atelier',''),
        ('76','30','桌面正反镜头','v1249-76-desk v1249-76-desk-return-ready v1249-76-atelier-return',''),
        ('77','31','实体书脊与阅读','v1249-77-spines v1249-77-spine-selected v1249-77-spine-read v1249-77-spine-return',''),
    ]
    assert {int(r[0]) for r in rows} == set(range(66,78))


def chapters(variant):
    selected = {}
    for number, key, title, common, extra in rows:
        spec = selected.setdefault(key, dict(source[key], images={}, optional={}, ids=''))
        spec['clip'] = {'01': 'dot-memory-02-orbit', '06': 'dot-chat-14-agent-context',
                        '11': 'atlas-notice-night', '14': 'dot-life-15-shelf-notice',
                        '17': 'dot-settings-context-scrolled', '19': 'dot-settings-todo-completed',
                        '20': 'dot-habitat-01-desk-orbit'}.get(key)
        if v1249:
            # Only gestures that changed need a short native recording.
            spec['clip'] = {'01': 'dot-memory-02-orbit',
                            '30': 'v1249-76-atelier-return',
                            '31': 'v1249-77-spine-selected'}.get(key)
            if key == '02': spec['nav_mode'] = 'threebutton'
            if key == '30':
                spec['clip_markers'] = ['v1249-76-desk', 'v1249-76-atelier-return',]
            if key == '31':
                spec['clip_markers'] = ['v1249-77-spine-selected', 'v1249-77-spine-return']
        spec['record'] = bool(spec['clip'])
        spec['ids'] += ' V' + number
        for name in (common + (' ' + extra if variant == 'after' else '')).split():
            spec['images'].setdefault(name + '.png', 'V' + number + '-' + title + '-' + name)
    return list(selected.values())

_install = walk.install

def install_and_check():
    _install()
    if os.environ['ATLAS_VARIANT'] == 'after' and sys.argv[1] == 'life':
        suite = 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#'
        cases = ['legacySharedMigrationPreservesCollisionsBothPositionsAndTrash',
                 'sharedGroupsUseOneIdentityAcrossActors',
                 'wholeBookClassificationIncludesCrossChapterSharedLinks',
                 'sharedAdministrationRemovesOnlySelectedLinksAndPreservesIndependentNotes',
                 'recentlyRemovedEventKeepsOwnerCompletionAndReminderUntilPurged']
        if followup: cases.append('activeCalendarDeleteDoesNotExposeOrChangeExistingTombstone')
        if v1249: cases.append('readingToolSourcesUseSameMaterializedPathsAsShelfAndNeverConfusePersonalGroups')
        run = walk.adb('shell','am','instrument','-w','-e','class',
                       ','.join(suite + case for case in cases), walk.RUNNER, timeout=180)
        print(walk.secure(run.stdout), flush=True)
        if f'OK ({len(cases)} tests)' not in run.stdout:
            raise RuntimeError('Room regressions did not pass')
        if followup:
            deletion = walk.adb('shell','am','instrument','-w','-e','class',
                'me.rerere.rikkahub.data.repository.HomeLifeRoomTest#directAgendaAndTaskDeletionCancelsRemindersAndDoesNotRestoreLegacy', walk.RUNNER, timeout=180)
            print(walk.secure(deletion.stdout), flush=True)
            if 'OK (1 test)' not in deletion.stdout:
                raise RuntimeError('Direct agenda/task deletion and reminder integration failed')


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
<title>InfoSET · Android 视觉对照</title><style>body{background:#0d1321;color:#e5e9f4;font:16px/1.65 system-ui;margin:auto;max-width:960px;padding:24px}
nav{display:flex;flex-wrap:wrap}a{color:#96ccff;display:inline-block;margin:4px 10px 4px 0}img{width:100%;max-width:420px;border-radius:14px}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:16px}article{min-width:0}section{margin-top:42px;border-top:1px solid #344055}
small,code{display:block;overflow-wrap:anywhere;color:#adc1dc}.bad{color:#ffac97}</style><h1>InfoSET　Android 视觉对照</h1>
<p>Android 35 · Pixel 6 AVD · x86_64 · 720×1560 · 280 dpi（V37 为 360 dpi、字号 200%）· 软件渲染。合成数据，共用测试脚本。模拟器离线，无模型推理、付费预热、真实同步或签名发行。星图使用同一初始视角与同一组样例内容，数据库自动分配的原子 ID、时间与动态相位会变化。组件直入另标。真机触感、帧率与不同厂商的光学效果未验。</p>"""
    if v1249:
        head += '<p>V66–V77 仅本轮改动。V70 两种实际系统导航模式；V73 改前仍可见 1248 的错误组机制，改后只验证真实用户文件夹与原书。V76/V77 短片来自实际运行路径。</p>'
    else:
        head += '<p>V53：叙说路由使用本地合成回执；运行中与深色大字为生产组件样例。均是静帧，不作为动态流畅度或真实调用证明。</p>'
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
    walk.install = install_and_check
    walk.main()
