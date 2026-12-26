import * as React from "react";
import { ArrowLeft, Maximize, ArrowRight, LockKeyhole, MessageCircle, LogOut, Send, X } from "lucide-react";
import { clearWebAuthToken, projectionRequest, requestWebAuthToken } from "~/services/api";
import "./projection.css";

type Input = { kind: string; x?: number; y?: number; text?: string };

export function PhoneProjection() {
  const stage = React.useRef<HTMLElement>(null);
  const [step, setStep] = React.useState<"checking" | "login" | "pin" | "setup" | "offline">("checking");
  const [password, setPassword] = React.useState("");
  const [attempt, setAttempt] = React.useState(0);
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

  React.useEffect(() => {
    const controller = new AbortController();
    setStep("checking");
    setNote("");
    void projectionRequest("status", "", undefined, controller.signal).then(({ status }) => {
      if (controller.signal.aborted) return;
      if (status === 204) setStep("pin");
      else if (status === 401) { clearWebAuthToken(); setStep("login"); }
      else if (status === 409 || status === 403) setStep("setup");
      else setStep("offline");
    }).catch(() => {
      if (!controller.signal.aborted) setStep("offline");
    });
    return () => controller.abort();
  }, [attempt]);

  function logout() {
    clearWebAuthToken();
    setPin("");
    setPassword("");
    setNote("");
    setStep("login");
  }

  async function login() {
    if (!password || busy) return;
    setBusy(true);
    setNote("");
    try {
      await requestWebAuthToken(password);
      setPassword("");
      setStep("pin");
    } catch {
      setNote("请核对手机设置里的访问密码和连接。");
    } finally {
      setBusy(false);
    }
  }

  async function pair() {
    if (busy || pin.length !== 8) return;
    setBusy(true);
    try {
      const result = await projectionRequest("pair", pin);
      if (result.status === 401) { logout(); return; }
      if (!result.ok) throw new Error();
      const key = (await result.json() as { ticket: string }).ticket;
      setPin("");
      if (!stage.current) {
        await projectionRequest("input", key, { kind: "end" });
        return;
      }
      active.current = key;
      setNote("请在手机上返回，离开 Web 设置");
      setTicket(key);
    } catch {
      setNote("配对未完成，请核对手机上当前的八位码，过期后重新生成。");
    } finally {
      setBusy(false);
    }
  }

  React.useEffect(() => {
    if (!ticket) {
      setDraft("");
      return;
    }
    active.current = ticket;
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
          active.current = "";
          setNote("投射已断开，请在手机上重新配对");
          setTicket("");
        }
        return;
      } finally {
        if (!abort.signal.aborted && ticket === active.current) timer = window.setTimeout(frame, document.hidden ? 800 : 105);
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

  return (
    <main className="is-sky" ref={stage}>
      <div className="is-stars" aria-hidden="true" />
      {ticket ? (
        <section className="is-live">
          <header>
            <button aria-label="返回" onClick={() => void send({ kind: "back" })}><ArrowLeft /></button>
            <span>InfoSET</span>
            <button aria-label="全屏" onClick={() => {
              if (document.fullscreenElement) void document.exitFullscreen();
              else void stage.current?.requestFullscreen?.();
            }}><Maximize /></button>
            <button aria-label="结束投射" onClick={() => { setTicket(""); setNote(""); }}><X /></button>
          </header>
          <div className="relative flex min-h-0 w-full flex-1 items-center justify-center">
            <img ref={screen} alt="" draggable={false} tabIndex={0}
              className="is-frame max-h-full w-auto max-w-full touch-none rounded-xl shadow-2xl outline-none select-none"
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
            <button aria-label="插入文字" type="submit" disabled={!draft}><Send size={17} />插入</button>
          </form>
        </section>
      ) : (
        <section className="is-welcome">
          <div className="is-eclipse" aria-hidden="true"><i /><b /></div>
          <h1>InfoSET</h1>
          <div className="is-glass" key={step}>
            {step === "checking" && <p role="status">正在连接手机…</p>}
            {step === "login" && (
              <form onSubmit={e => { e.preventDefault(); void login(); }}>
                <h2>连接手机</h2>
                <p>输入手机上设置的 Web 访问密码</p>
                <label><LockKeyhole size={18} />
                  <input aria-label="访问密码" type="password" autoFocus autoComplete="current-password"
                    value={password} placeholder="访问密码" onChange={e => setPassword(e.target.value)} />
                  <button disabled={busy || !password} type="submit" aria-label="登录"><ArrowRight /></button>
                </label>
              </form>
            )}
            {step === "pin" && (
              <form onSubmit={e => { e.preventDefault(); void pair(); }}>
                <h2>投射手机画面</h2>
                <p>在手机的 Web 服务器里轻点「投射到电脑或 iPad」</p>
                <label>
                  <input aria-label="配对码" inputMode="numeric" autoComplete="off" autoFocus
                    placeholder="8 位配对码" maxLength={8} value={pin}
                    onChange={e => setPin(e.target.value.replace(/\D/g, "").slice(0, 8))} />
                  <button disabled={busy || pin.length !== 8} type="submit" aria-label="连接"><ArrowRight /></button>
                </label>
                <small>配对码 90 秒内有效</small>
              </form>
            )}
            {(step === "setup" || step === "offline") && (
              <>
                <h2>{step === "setup" ? "在手机上开启身份验证" : "暂时连不上手机"}</h2>
                <p>{step === "setup" ? "停止 Web 服务，设置访问密码并开启身份验证，再启动服务。" : "请核对 Web 服务是否运行，或用 USB 连接电脑。"}</p>
                <button onClick={() => setAttempt(n => n + 1)}>重新连接</button>
              </>
            )}
            {note && <p role="status">{note}</p>}
          </div>
          <nav>
            <a href="/chat"><MessageCircle size={17} />仅用网页聊天</a>
            {step === "pin" && <button disabled={busy} onClick={logout}><LogOut size={16} />退出登录</button>}
          </nav>
          <small>请在可信网络或 USB 连接下使用</small>
        </section>
      )}
    </main>
  );
}
