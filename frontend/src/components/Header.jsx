import { useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams, useLocation } from 'react-router-dom'
// no Github icon: lucide removed brand icons — Code2 stands in for the repo link
import { Search, Bell, ChevronDown, Code2, HeartPulse, Activity, Database, LogOut, Menu } from 'lucide-react'
import Avatar from './Avatar'
import { api } from '../api'
import { displayName, logout, useSession } from '../auth'

/** Small hook: close a popover when the user clicks anywhere outside it. */
function useClickOutside(onOutside) {
  const ref = useRef(null)
  useEffect(() => {
    const handler = (e) => {
      if (ref.current && !ref.current.contains(e.target)) onOutside()
    }
    document.addEventListener('pointerdown', handler)
    return () => document.removeEventListener('pointerdown', handler)
  }, [onOutside])
  return ref
}

/** Total Kafka backlog across every worker (the Phase 8 lag widget) — polled every 5s. */
function useQueued() {
  const [queued, setQueued] = useState(null)
  useEffect(() => {
    let alive = true
    const tick = () => api.lag()
      .then((d) => alive && setQueued(d.totalLag ?? null)).catch(() => alive && setQueued(null))
    tick()
    const id = setInterval(tick, 5000)
    return () => { alive = false; clearInterval(id) }
  }, [])
  return queued
}

export default function Header({ onMenu }) {
  const queued = useQueued()
  const { user } = useSession()
  const name = displayName(user?.email)
  const navigate = useNavigate()
  const location = useLocation()
  const [params] = useSearchParams()
  const [q, setQ] = useState(params.get('q') || '')
  const [open, setOpen] = useState(null) // 'bell' | 'profile' | null
  const popRef = useClickOutside(() => setOpen(null))

  // Search filters candidate tables in place (?q=); from anywhere else it
  // lands on the all-candidates view with the query applied.
  const submit = (e) => {
    e.preventDefault()
    const query = q.trim()
    const base = location.pathname.startsWith('/jobs/') ? location.pathname : '/candidates'
    navigate(query ? `${base}?q=${encodeURIComponent(query)}` : base)
  }

  const menuItem = 'flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm text-dim transition hover:bg-white/5 hover:text-ink'

  return (
    <header className="card relative z-20 mb-4 flex items-center gap-2 px-2.5 py-2 !rounded-2xl sm:mb-6 sm:gap-4 sm:px-4 sm:py-2.5" ref={popRef}>
      <button onClick={onMenu} title="Menu" aria-label="Open the menu"
              className="rounded-xl p-2 text-dim transition hover:bg-white/5 hover:text-ink lg:hidden">
        <Menu size={18} />
      </button>
      <form onSubmit={submit} className="flex min-w-0 flex-1 items-center gap-2 rounded-xl bg-white/5 px-3 py-2 ring-1 ring-white/10 transition focus-within:ring-cyan/50">
        <Search size={15} className="shrink-0 text-dim" />
        <input
          value={q}
          onChange={(e) => setQ(e.target.value)}
          placeholder="Search candidates…"
          className="w-full bg-transparent text-sm outline-none placeholder:text-dim/70"
        />
      </form>

      {/* this dot is real: SSE keeps the tables current — click to watch the topics */}
      <a href="http://localhost:8085" target="_blank" rel="noreferrer"
         title="Open Kafka UI — the stream behind this dot"
         className="hidden items-center gap-1.5 rounded-full bg-white/5 px-2.5 py-1 text-[11px] text-dim ring-1 ring-white/10 transition hover:text-ink sm:flex">
        <span className={`h-1.5 w-1.5 animate-pulse rounded-full ${queued > 0
          ? 'bg-marigold shadow-[0_0_8px_rgba(228,149,43,0.9)]' : 'bg-emerald-400 shadow-[0_0_8px_rgba(52,211,153,0.9)]'}`} />
        {queued > 0 ? <span className="tabular-nums text-marigold">{queued.toLocaleString()} queued</span> : 'pipeline live'}
      </a>

      <div className="relative">
        <button onClick={() => setOpen(open === 'bell' ? null : 'bell')}
                className="rounded-xl p-2 text-dim transition hover:bg-white/5 hover:text-ink" title="Notifications">
          <Bell size={17} />
        </button>
        {open === 'bell' && (
          <div className="popover absolute right-0 top-11 w-72 p-4">
            <div className="mb-1 text-sm font-medium">Notifications</div>
            <p className="text-xs text-dim">
              Quiet for now — recruiter notifications ride the <code className="text-cyan">shortlist.updated</code> topic
              and arrive with Phase 8's rerank flow.
            </p>
          </div>
        )}
      </div>

      <div className="relative">
        <button onClick={() => setOpen(open === 'profile' ? null : 'profile')}
                className="flex items-center gap-2.5 rounded-xl px-1.5 py-1 transition hover:bg-white/5">
          <Avatar name={name} size={32} />
          <div className="hidden leading-tight text-left md:block">
            <div className="text-sm font-medium">{name}</div>
            <div className="text-[11px] capitalize text-dim">{user?.role?.toLowerCase()}</div>
          </div>
          <ChevronDown size={14} className={`text-dim transition ${open === 'profile' ? 'rotate-180' : ''}`} />
        </button>
        {open === 'profile' && (
          <div className="popover absolute right-0 top-12 w-60 p-2">
            <div className="truncate px-3 py-2 text-xs text-dim" title={user?.email}>
              Signed in as <span className="text-ink">{user?.email}</span>
            </div>
            <a className={menuItem} href="https://github.com/Prabal-pratik-singh/Enterprise-level-ATS" target="_blank" rel="noreferrer">
              <Code2 size={15} /> Project on GitHub
            </a>
            <a className={menuItem} href="http://localhost:8082/actuator/health" target="_blank" rel="noreferrer">
              <HeartPulse size={15} /> API health
            </a>
            <a className={menuItem} href="http://localhost:8085" target="_blank" rel="noreferrer">
              <Activity size={15} /> Kafka UI
            </a>
            <a className={menuItem} href="http://localhost:9001" target="_blank" rel="noreferrer">
              <Database size={15} /> MinIO console
            </a>
            <div className="my-1 h-px bg-white/10" />
            <button onClick={logout} className={`${menuItem} w-full`}>
              <LogOut size={15} /> Sign out
            </button>
          </div>
        )}
      </div>
    </header>
  )
}
