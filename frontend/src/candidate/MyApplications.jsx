import { useCallback, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { ChevronDown } from 'lucide-react'
import { api } from '../api'
import { openEvents } from '../sse'
import CandidateStatus from './CandidateStatus'

// The dot's colour per step; every other step is violet
const STEP_DOTS = {
  'In review': 'bg-cyan',
  'Not selected': 'bg-white/40',
  "We couldn't read your resume": 'bg-amber-400',
}

/**
 * My applications (C5 tracker): each application's status and what happened so far, oldest step first.
 * Live — the account's event stream says when one of them moves, and that one is loaded again.
 */
export default function MyApplications({ user }) {
  const [apps, setApps] = useState(null)        // null = still loading
  const [error, setError] = useState(null)
  const [openId, setOpenId] = useState(null)    // the expanded one; the newest at first
  const [timelines, setTimelines] = useState({}) // applicationId → steps
  const [feedback, setFeedback] = useState({})   // applicationId → "why not selected" (only for those)

  const loadTimeline = useCallback((id) => {
    api.applicationTimeline(id).then((steps) => setTimelines((all) => ({ ...all, [id]: steps }))).catch(() => {})
  }, [])

  const loadList = useCallback(() => api.myApplications().then((list) => {
    setApps(list)
    return list
  }), [])

  useEffect(() => {
    loadList().then((list) => {   // newest first: open it, it is the one most likely to be moving
      if (list.length) {
        setOpenId(list[0].applicationId)
        loadTimeline(list[0].applicationId)
      }
    }).catch((e) => setError(e.message))
  }, [user.emailVerified, loadList, loadTimeline])   // verifying links older applications — load again

  const shown = useRef(new Set())   // ids on screen, for the live handler below
  useEffect(() => { shown.current = new Set((apps || []).map((app) => app.applicationId)) }, [apps])

  // live: {"applicationId", "status"} whenever one of this account's applications moves
  useEffect(() => openEvents('/api/candidate/profile/events', (type, data) => {
    if (type !== 'application') return
    const update = JSON.parse(data)
    if (!shown.current.has(update.applicationId)) loadList().catch(() => {})   // e.g. sent from another tab
    setApps((list) => list?.map((app) => (app.applicationId === update.applicationId ? { ...app, status: update.status } : app)))
    loadTimeline(update.applicationId)
  }), [loadList, loadTimeline])

  // Safety net for a missed push: an event sent before this page's stream was connected is never
  // replayed (seen live: the pipeline finished 2 s after the click). While the open application is
  // still on its way, look again every few seconds; it stops once there is an outcome.
  const movingId = apps?.find((app) => app.applicationId === openId && app.status === 'RECEIVED')?.applicationId
  useEffect(() => {
    if (!movingId) return undefined
    const timer = setInterval(() => {
      loadList().catch(() => {})
      loadTimeline(movingId)
    }, 4000)
    return () => clearInterval(timer)
  }, [movingId, loadList, loadTimeline])

  // "Why not selected": asked for when a not-selected application is open (also when it turns so live);
  // the API answers available:false unless the job shares feedback
  const openApp = apps?.find((app) => app.applicationId === openId)
  useEffect(() => {
    if (openApp?.status !== 'NOT_SELECTED') return
    const id = openApp.applicationId
    api.applicationFeedback(id).then((f) => setFeedback((all) => ({ ...all, [id]: f }))).catch(() => {})
  }, [openApp?.applicationId, openApp?.status])

  const toggle = (id) => {
    setOpenId(openId === id ? null : id)
    if (openId !== id) loadTimeline(id)
  }

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">My applications</h1>
        <p className="mt-1 text-sm text-dim">Each step as it happens — this page updates on its own.</p>
      </div>

      {error && <p className="text-sm text-rose-400">{error}</p>}
      {!error && apps === null && <p className="text-sm text-dim">Loading…</p>}
      {!error && apps?.length === 0 && (
        <p className="card p-5 text-sm text-dim !rounded-2xl">
          {user.emailVerified
            ? <>No applications yet. <Link to="/candidate/jobs" className="text-cyan hover:underline">Find jobs →</Link></>
            : 'Verify your e-mail first — applications you already sent with it will then appear here.'}
        </p>
      )}
      {!error && apps?.length > 0 && (
        <ul className="space-y-3">
          {apps.map((app) => {
            const open = openId === app.applicationId
            return (
              <li key={app.applicationId} data-testid="application" className="card p-4 !rounded-2xl">
                <button onClick={() => toggle(app.applicationId)} aria-expanded={open}
                        className="flex w-full flex-wrap items-center gap-x-3 gap-y-1 text-left">
                  <div className="min-w-0 flex-1">
                    <div className="font-medium">{app.jobTitle || 'Job no longer listed'}</div>
                    <div className="text-xs text-dim">Applied {new Date(app.appliedAt).toLocaleDateString()}</div>
                  </div>
                  <CandidateStatus status={app.status} />
                  <ChevronDown size={16} className={`text-dim transition ${open ? 'rotate-180' : ''}`} />
                </button>
                {open && <Timeline steps={timelines[app.applicationId]} />}
                {open && app.status === 'NOT_SELECTED' && <WhyNotSelected feedback={feedback[app.applicationId]} />}
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}

// The matcher's six parts, in the words a candidate would use
const PARTS = {
  skill_match: 'Skills',
  experience_fit: 'Experience',
  project_relevance: 'Projects',
  education: 'Education',
  certifications: 'Certifications',
  resume_quality: 'Resume quality',
}

/** Shown only when the employer shares feedback; otherwise the neutral "Not selected" chip is all there is. */
function WhyNotSelected({ feedback }) {
  if (!feedback?.available) return null
  const otherReasons = feedback.reasons.filter((reason) => !reason.startsWith('MISSING'))
  return (
    <div data-testid="feedback" className="mt-4 space-y-3 border-t border-white/10 pt-3 text-sm">
      <div>
        <h3 className="font-medium">Why not selected</h3>
        <p className="text-xs text-dim">This employer shares how your resume matched the job — each part out of 100%.</p>
      </div>
      <ul className="space-y-1.5">
        {Object.entries(feedback.breakdown).map(([part, value]) => (
          <li key={part} className="grid grid-cols-[7.5rem_1fr_3rem] items-center gap-2 text-xs">
            <span className="text-dim">{PARTS[part] || part}</span>
            <span className="h-1.5 overflow-hidden rounded-full bg-white/10">
              <span className="block h-full rounded-full bg-cyan/70" style={{ width: `${Math.round(value * 100)}%` }} />
            </span>
            <span className="text-right tabular-nums">{Math.round(value * 100)}%</span>
          </li>
        ))}
      </ul>
      {feedback.missingMustHaves.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5 text-xs">
          <span className="text-dim">Missing must-haves:</span>
          {feedback.missingMustHaves.map((skill) => (
            <span key={skill} className="rounded-md bg-rose-400/10 px-1.5 py-0.5 text-rose-300 ring-1 ring-rose-400/20">{skill}</span>
          ))}
        </div>
      )}
      {otherReasons.length > 0 && (
        <ul className="flex flex-wrap gap-1.5 text-xs">
          {otherReasons.map((reason, i) => (
            <li key={`${i}-${reason}`} className="rounded-lg bg-white/5 px-2 py-0.5 text-dim ring-1 ring-white/10">{reason}</li>
          ))}
        </ul>
      )}
    </div>
  )
}

function Timeline({ steps }) {
  if (!steps) return <p className="mt-3 text-sm text-dim">Loading…</p>
  return (
    <ol data-testid="timeline" className="mt-4 ml-1.5 space-y-3 border-l border-white/15 pl-5">
      {steps.map((step) => (
        <li key={step.step} className="relative">
          <span className={`absolute -left-[26px] top-1.5 h-2.5 w-2.5 rounded-full ring-4 ring-panel ${STEP_DOTS[step.step] || 'bg-violet'}`} />
          <div className="text-sm">{step.step}</div>
          <div className="text-xs text-dim">
            {new Date(step.at).toLocaleString([], { dateStyle: 'medium', timeStyle: 'medium' })}
          </div>
        </li>
      ))}
    </ol>
  )
}
