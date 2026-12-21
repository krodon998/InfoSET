import * as React from "react";
import { ArrowLeft, Maximize, MonitorSmartphone, Send, X } from "lucide-react";
import { projectionRequest } from "~/services/api";
import { Button } from "~/components/ui/button";

type Input = { kind: string; x?: number; y?: number; text?: string };

export function PhoneProjection() {
  const dialog = React.useRef<HTMLDialogElement>(null);
  const screen = React.useRef<HTMLImageElement>(null);
  const [pin, setPin] = React.useState("");
  const [ticket, setTicket] = React.useState("");
  const [note, setNote] = React.useState("");
  const [draft, setDraft] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const pending = React.useRef<Input[]>([]);
  const sending = React.useRef(false);
  const active = React.useRef("");
  const pointer = React.useRef<number | null>(null);

  async function pair() {
    if (busy || pin.length !== 8) return;
    setBusy(true);
    try {
      const result = await projectionRequest("pair", pin);
      if (!result.ok) throw new Error();
      const key = (await result.json() as { ticket: string }).ticket;
      setPin("");
      if (!dialog.current?.open) {
        await projectionRequest("input", key, { kind: "end" });
        return;
      }
      active.current = key;
      setNote("请在手机上返回，离开 Web 设置");
      setTicket(key);
    } catch {
      setNote("请确认手机已开启身份验证，重新登录并检查配对码");
    } finally {
      setBusy(false);
    }
  }

  React.useEffect(() => {
    if (!ticket) return;
    const abort = new AbortController();
    const img = screen.current;
    let url = "";
    let timer = 0;
    const frame = async () => {
      try {
        if (!document.hidden) {
          const result = await projectionRequest("frame", ticket, undefined, abort.signal);
          if (!result.ok) throw new Error();
          if (result.status === 204) {
            img?.removeAttribute("src");
            setNote("请在手机上返回，离开 Web 设置或完成弹窗操作");
          } else {
            const blob = await result.blob();
            if (abort.signal.aborted || !img || document.hidden) return;
            const old = url;
            url = URL.createObjectURL(blob);
            img.src = url;
            if (old) URL.revokeObjectURL(old);
            setNote("");
          }
        } else img?.removeAttribute("src");
      } catch {
        if (!abort.signal.aborted) {
          setNote("投射已断开，请在手机上重新配对");
          setTicket("");
        }
        return;
      } finally {
        if (!abort.signal.aborted) timer = window.setTimeout(frame, document.hidden ? 800 : 105);
      }
    };
    const hide = () => { if (document.hidden) img?.removeAttribute("src"); };
    document.addEventListener("visibilitychange", hide);
    void frame();
    return () => {
      document.removeEventListener("visibilitychange", hide);
      abort.abort();
      window.clearTimeout(timer);
      pending.current = [];
      active.current = "";
      pointer.current = null;
      if (url) URL.revokeObjectURL(url);
      img?.removeAttribute("src");
      void projectionRequest("input", ticket, { kind: "end" }).catch(() => {});
    };
  }, [ticket]);

  async function send(event: Input) {
    if (!ticket || ticket !== active.current) return;
    const queue = pending.current;
    if (event.kind === "move" && queue[queue.length - 1]?.kind === "move") queue.pop();
    queue.push(event);
    if (sending.current) return;
    sending.current = true;
    try {
      while (queue.length && ticket === active.current) {
        const next = queue.shift()!;
        const result = await projectionRequest("input", ticket, next);
        if (next.kind === "text") {
          if (result.ok) setDraft((d) => d === next.text ? "" : d);
          else setNote("请先点手机画面里的输入框");
        }
      }
    } catch {
      if (active.current === ticket) {
        setNote("连接中断，请重新配对");
        setTicket("");
      }
    } finally {
      sending.current = false;
    }
  }
  function point(e: React.PointerEvent<HTMLImageElement>, kind: string) {
    const view = e.currentTarget;
    if (kind === "down" && pointer.current === null) {
      pointer.current = e.pointerId;
      view.setPointerCapture(e.pointerId);
    }
    if (pointer.current !== e.pointerId) return;
    const r = view.getBoundingClientRect();
    const clamp = (v: number) => Math.min(1, Math.max(0, v));
    void send({ kind, x: clamp((e.clientX - r.left) / r.width), y: clamp((e.clientY - r.top) / r.height) });
    if (kind === "up" || kind === "cancel") pointer.current = null;
  }

  return <>
    <Button variant="ghost" onClick={() => { setNote(""); dialog.current?.showModal(); }}>
      <MonitorSmartphone />手机投射
    </Button>
    <dialog ref={dialog} aria-label="InfoSET 手机投射"
      className="m-auto h-dvh max-h-none w-screen max-w-none bg-slate-950 text-slate-100 backdrop:bg-black"
      onClose={() => { setPin(""); setDraft(""); setTicket(""); }}>
      <div className="flex h-full flex-col items-center gap-2 bg-radial from-indigo-900/40 to-slate-950 p-2">
        <div className="flex w-full max-w-3xl items-center gap-2">
          <Button variant="ghost" aria-label="返回" disabled={!ticket} onClick={() => void send({kind:"back"})}><ArrowLeft /></Button>
          <span className="flex-1 text-center tracking-widest">InfoSET · 手机投射</span>
          <Button variant="ghost" aria-label="全屏" onClick={() => {
            if (document.fullscreenElement) void document.exitFullscreen();
            else void dialog.current?.querySelector("div")?.requestFullscreen?.();
          }}><Maximize /></Button>
          <Button variant="ghost" aria-label="结束" onClick={() => dialog.current?.close()}><X /></Button>
        </div>
        {!ticket ? <form className="my-auto flex max-w-sm flex-col gap-5 rounded-3xl border border-white/15 bg-white/5 p-7 text-center shadow-xl"
          onSubmit={(e) => { e.preventDefault(); void pair(); }}>
          <MonitorSmartphone className="mx-auto size-10 text-indigo-200" />
          <p>在手机的 Web 服务器设置轻点「投射到电脑或 iPad」，输入一次性配对码。</p>
          <input aria-label="配对码" inputMode="numeric" autoComplete="off" placeholder="8 位配对码"
            className="rounded-full bg-white/10 p-3 text-center tracking-widest" value={pin}
            onChange={e => setPin(e.target.value.replace(/\D/g, "").slice(0,8))} />
          <Button disabled={busy || pin.length !== 8} type="submit">连接</Button>
          <small>仅在可信网络使用。手机需保持 InfoSET 在前台。</small>
          <span role="status">{note}</span>
        </form> : <>
          <div className="relative flex min-h-0 w-full flex-1 items-center justify-center">
            <img ref={screen} alt="" draggable={false} tabIndex={0}
              className="max-h-full w-auto max-w-full touch-none rounded-xl shadow-2xl outline-none select-none"
              onPointerDown={e => { e.currentTarget.focus(); point(e,"down"); }}
              onPointerMove={e => point(e,"move")} onPointerUp={e => point(e,"up")} onPointerCancel={e => point(e,"cancel")}
              onContextMenu={e => e.preventDefault()}
              onWheel={e => {
                if (sending.current || pointer.current !== null || Math.abs(e.deltaY) < 1) return;
                const dir = Math.sign(e.deltaY);
                void send({kind:"down",x:.5,y:.5+dir*.13});
                void send({kind:"move",x:.5,y:.5});
                void send({kind:"move",x:.5,y:.5-dir*.12});
                void send({kind:"up",x:.5,y:.5-dir*.12});
              }}
              onKeyDown={e => {
                if (e.ctrlKey || e.metaKey || e.altKey || e.nativeEvent.isComposing) return;
                if (e.key === "Backspace") void send({kind:"delete"});
                else if (e.key === "Enter") void send({kind:"enter"});
                else if (e.key.length === 1) void send({kind:"text",text:e.key});
                else return;
                e.preventDefault();
              }} />
            {note && <p className="pointer-events-none absolute rounded-full bg-black/70 px-5 py-2 text-sm" role="status">{note}</p>}
          </div>
          <form className="flex w-full max-w-xl items-center gap-2" onSubmit={e => {
            e.preventDefault();
            if (draft) void send({kind:"text",text:draft});
          }}>
            <input aria-label="插入文字" value={draft} maxLength={8192} placeholder="先点画面中的输入框，在这里打字"
              onChange={e => setDraft(e.target.value)} className="min-w-0 flex-1 rounded-full bg-white/10 px-4 py-2" />
            <Button aria-label="插入文字" type="submit" disabled={!draft}><Send />插入</Button>
          </form>
        </>}
      </div>
    </dialog>
  </>;
}
