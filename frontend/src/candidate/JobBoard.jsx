import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { Check, ChevronDown, FileText, Info, MailWarning, MapPin, Search, Send } from 'lucide-react'
import { api } from '../api'

// How each eligibility level reads (the API's own levels), and its colour
const LEVELS = {
  ELIGIBLE: ['Eligible', 'bg-emerald-400/15 text-emerald-300 ring-emerald-400/30'],
  PARTLY: ['Partly eligible', 'bg-amber-400/15 text-amber-300 ring-amber-400/30'],
  NOT_YET: ['Not eligible yet', 'bg-rose-400/15 text-rose-300 ring-rose-400/30'],
}

const MIN_MATCH = [['', 'Any match'], ['25', '25%+'], ['50', '50%+'], ['75', '75%+']]

/**
 * Jobs for you (C5): every open job scored against your profile with the same engine recruiters use,
 * best match first. Eligibility and the reasons come straight from the API; Apply sends your profile
 * resume as a normal application.
 */
export default function JobBoard({ user }) {
  const [q, setQ] = useState('')
  const [query, setQuery] = useState('')         // q, once typing pauses
  const [location, setLocation] = useState('')
  const [minMatch, setMinMatch] = useState('')
  const [jobs, setJobs] = useState(null)         // null = still loading
  const [error, setError] = useState(null)
  const [locations, setLocations] = useState([])

  useEffect(() => {
    const pause = setTimeout(() => setQuery(q.trim()), 300)
    return () => clearTimeout(pause)
  }, [q])

  useEffect(() => {
    let current = true   // a slower, older answer must not overwrite a newer one
    setError(null)
    api.candidateJobs({ q: query, location, minMatch })
      .then((list) => {
        if (!current) return
        setJobs(list)
        if (!query && !location && !minMatch) {   // the full list: offer every place it has
          setLocations([...new Set(list.map((job) => job.location).filter(Boolean))].sort())
        }
      })
      .catch((e) => { if (current) setError(e.message) })
    return () => { current = false }
  }, [query, location, minMatch])

  const markApplied = (jobId) =>
    setJobs((list) => list.map((job) => (job.jobId === jobId ? { ...job, applied: true } : job)))
  const noProfile = jobs?.length > 0 && jobs.every((job) => job.matchPercent == null)

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">Jobs for you</h1>
        <p className="mt-1 text-sm text-dim">Open jobs, best match first — scored the way recruiters rank applications.</p>
      </div>

      {!user.emailVerified && (
        <Link to="/candidate" className="card flex items-start gap-3 p-4 text-sm ring-1 ring-marigold/30 !rounded-2xl">
          <MailWarning size={18} className="mt-0.5 shrink-0 text-marigold" />
          <span>Verify your e-mail on the dashboard before you apply — your application is sent with it. <span className="text-cyan">Verify →</span></span>
        </Link>
      )}
      {noProfile && (
        <Link to="/candidate/resume" className="card flex items-start gap-3 p-4 text-sm !rounded-2xl">
          <FileText size={18} className="mt-0.5 shrink-0 text-cyan" />
          <span>Upload your resume to see how well you match each job. <span className="text-cyan">Upload →</span></span>
        </Link>
      )}

      <div className="card flex flex-wrap items-center gap-2 p-3 !rounded-2xl">
        {/* phones: the search gets its own row and the two menus share the next one */}
        <label className="flex min-w-0 basis-full items-center gap-2 rounded-lg bg-white/5 px-3 py-2 ring-1 ring-white/10 focus-within:ring-violet/50 sm:flex-1 sm:basis-52">
          <Search size={14} className="shrink-0 text-dim" />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search job titles" aria-label="Search job titles"
                 className="min-w-0 flex-1 bg-transparent text-sm outline-none placeholder:text-dim/60" />
        </label>
        <select value={location} onChange={(e) => setLocation(e.target.value)} aria-label="Location"
                className="min-w-0 flex-1 rounded-lg bg-panel px-3 py-2 text-sm text-ink ring-1 ring-white/10 outline-none sm:flex-none">
          <option value="">All locations</option>
          {locations.map((place) => <option key={place} value={place}>{place}</option>)}
        </select>
        <select value={minMatch} onChange={(e) => setMinMatch(e.target.value)} aria-label="Minimum match"
                className="min-w-0 flex-1 rounded-lg bg-panel px-3 py-2 text-sm text-ink ring-1 ring-white/10 outline-none sm:flex-none">
          {MIN_MATCH.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </div>

      {error && <p className="text-sm text-rose-400">{error}</p>}
      {!error && jobs === null && <p className="text-sm text-dim">Loading…</p>}
      {!error && jobs?.length === 0 && (
        <p className="card p-5 text-sm text-dim !rounded-2xl">No open jobs match these filters.</p>
      )}
      {!error && jobs?.length > 0 && (
        <ul className="space-y-3">
          {jobs.map((job) => <JobCard key={job.jobId} job={job} user={user} onApplied={markApplied} />)}
        </ul>
      )}
    </div>
  )
}

function JobCard({ job, user, onApplied }) {
  const [open, setOpen] = useState(false)
  const fit = job.eligibility   // null until the candidate's resume has been read
  const [label, tone] = LEVELS[fit?.level] || []

  return (
    <li data-testid="job-card" className="card p-4 !rounded-2xl">
      <div className="flex items-start gap-3">
        <div className="min-w-0 flex-1">
          <h2 className="font-medium leading-snug">{job.title}</h2>
          <div className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-dim">
            <span className="flex items-center gap-1"><MapPin size={12} /> {job.location || 'Location not set'}</span>
            {fit && <span>{experienceLine(fit.experience)}</span>}
          </div>
        </div>
        <MatchBadge percent={job.matchPercent} level={fit?.level} />
      </div>

      {fit && (
        <div className="mt-3 space-y-2 text-sm">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className={`rounded-full px-2.5 py-0.5 text-xs font-medium ring-1 ${tone}`}>{label}</span>
            {fit.missingMustHaves.map((skill) => (
              <span key={skill} className="rounded-md bg-rose-400/10 px-1.5 py-0.5 text-xs text-rose-300 ring-1 ring-rose-400/20">
                missing {skill}
              </span>
            ))}
          </div>
          <p className="text-dim">{fit.summary}</p>
        </div>
      )}

      <div className="mt-3 flex flex-wrap items-center justify-between gap-2">
        <button onClick={() => setOpen(!open)} aria-expanded={open} className="flex items-center gap-1 text-sm text-cyan hover:underline">
          {open ? 'Hide details' : 'Why this match'}
          <ChevronDown size={14} className={`transition ${open ? 'rotate-180' : ''}`} />
        </button>
        <ApplyButton job={job} user={user} onApplied={onApplied} />
      </div>

      {open && (
        <div className="mt-3 space-y-3 border-t border-white/10 pt-3 text-sm">
          {job.description && <p className="text-dim">{job.description}</p>}
          <ul className="flex flex-wrap gap-1.5" aria-label="reasons">
            {job.why.map((reason, i) => (
              <li key={`${i}-${reason}`} className={`rounded-lg px-2 py-0.5 text-xs ring-1 ${reasonTone(reason)}`}>{reason}</li>
            ))}
          </ul>
          <p className="flex items-start gap-1.5 text-xs text-dim">
            <Info size={13} className="mt-0.5 shrink-0" />
            Recruiters score your resume file — edits you made on My Resume are not sent with an application.
          </p>
        </div>
      )}
    </li>
  )
}

function MatchBadge({ percent, level }) {
  if (percent == null) {
    return <div className="shrink-0 rounded-xl bg-white/5 px-3 py-1.5 text-center text-xs text-dim ring-1 ring-white/10">no match yet</div>
  }
  const tone = level === 'ELIGIBLE' ? 'text-emerald-300 ring-emerald-400/30'
    : level === 'NOT_YET' ? 'text-rose-300 ring-rose-400/30' : 'text-amber-300 ring-amber-400/30'
  return (
    <div className={`shrink-0 rounded-xl bg-white/5 px-3 py-1.5 text-center ring-1 ${tone}`}>
      <div className="text-lg font-semibold leading-none tabular-nums">{percent.toFixed(1)}%</div>
      <div className="mt-1 text-[10px] uppercase tracking-wider text-dim">match</div>
    </div>
  )
}

function ApplyButton({ job, user, onApplied }) {
  const [state, setState] = useState(null)   // null | 'sending' | an error sentence from the API

  if (job.applied) {
    return (
      <span className="flex items-center gap-2 text-sm">
        <span className="flex items-center gap-1 text-emerald-300"><Check size={14} /> Applied</span>
        <Link to="/candidate/applications" className="text-cyan hover:underline">Track →</Link>
      </span>
    )
  }
  if (job.matchPercent == null) {   // no resume read yet — the API would answer 409
    return (
      <Link to="/candidate/resume" className="flex items-center gap-1.5 rounded-xl bg-white/10 px-3 py-1.5 text-sm hover:bg-white/15">
        <FileText size={14} /> Upload your resume first
      </Link>
    )
  }
  if (!user.emailVerified) {        // the API would answer 403
    return (
      <Link to="/candidate" className="flex items-center gap-1.5 rounded-xl bg-white/10 px-3 py-1.5 text-sm text-marigold hover:bg-white/15">
        <MailWarning size={14} /> Verify your e-mail first
      </Link>
    )
  }

  const apply = async () => {
    setState('sending')
    try {
      await api.applyToJob(job.jobId)
      onApplied(job.jobId)
    } catch (e) {
      if (/already applied/.test(e.message)) onApplied(job.jobId)   // e.g. sent from another tab
      else setState(e.message)
    }
  }

  return (
    <div className="flex flex-col items-end gap-1">
      <button onClick={apply} disabled={state === 'sending'}
              className="flex items-center gap-1.5 rounded-xl bg-gradient-to-r from-violet to-cyan px-4 py-1.5 text-sm font-medium text-white shadow-lg shadow-violet/30 disabled:opacity-50">
        <Send size={14} /> {state === 'sending' ? 'Applying…' : 'Apply with my resume'}
      </button>
      {state && state !== 'sending' && <p className="max-w-xs text-right text-xs text-rose-400">{state}</p>}
    </div>
  )
}

/** "74 months · this job asks 36" — in the API's own unit, months. */
function experienceLine({ you, asked }) {
  return asked === 0 ? `${you} months · no experience bar` : `${you} months · this job asks ${asked}`
}

// The engine's reasons, coloured by what they say: what counts against you, what counts for you
function reasonTone(reason) {
  const text = reason.toLowerCase()
  if (text.startsWith('missing') || text.includes('below half') || text.includes('cap the score')) {
    return 'bg-rose-400/10 text-rose-300 ring-rose-400/20'
  }
  if (text.startsWith('matched must-have')) return 'bg-emerald-400/10 text-emerald-300 ring-emerald-400/20'
  if (text.startsWith('nice-to-have') || text.startsWith('relevant project')) return 'bg-cyan/10 text-cyan ring-cyan/20'
  return 'bg-white/5 text-dim ring-white/10'
}
