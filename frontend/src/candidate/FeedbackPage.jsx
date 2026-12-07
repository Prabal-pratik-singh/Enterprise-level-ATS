import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { CheckCircle2, Lightbulb, Sparkles, Target, TrendingDown, TrendingUp, XCircle } from 'lucide-react'
import { api } from '../api'

/**
 * Resume feedback (C4): the latest report — what changed since the previous resume, the top matching open
 * jobs with their gaps, the rule checklist and the written suggestions. A new resume version takes a short
 * while (read → classified → report); until its report exists this page looks again every 5 s, for a while.
 */
export default function FeedbackPage() {
  const [feedback, setFeedback] = useState(undefined)   // undefined = loading, null = could not load
  const [latest, setLatest] = useState(null)            // the newest resume version: { version, status }

  const load = useCallback(() => Promise.all([
    api.myFeedback().then(setFeedback).catch(() => setFeedback(null)),
    api.myProfile().then((view) => setLatest(view?.latestResume ?? null)).catch(() => {}),
  ]), [])
  useEffect(() => { load() }, [load])

  const report = feedback?.available ? feedback.report : null
  const latestVersion = latest?.version ?? null
  // a version that could not be read never gets a report — there is nothing to wait for
  const unreadable = latest?.status?.endsWith('FAILED') ?? false
  const preparing = latestVersion != null && !unreadable && (!report || report.resumeVersion < latestVersion)
  // …but a version between the newest report and the unreadable one may still be on its way
  const olderOnItsWay = unreadable && latestVersion - 1 > (report?.resumeVersion ?? 0)
  const waiting = preparing || olderOnItsWay
  useEffect(() => {
    if (!waiting) return undefined
    let tries = 0
    const timer = setInterval(() => { if (++tries > 36) clearInterval(timer); else load() }, 5000)   // ~3 minutes
    return () => clearInterval(timer)
  }, [waiting, load])

  if (feedback === undefined) return <p className="text-sm text-dim">Loading…</p>
  if (feedback === null) return <p className="text-sm text-rose-400">Could not load your feedback — try again later.</p>

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">Resume feedback</h1>
        <p className="mt-1 text-sm text-dim">
          {report
            ? <>From resume version {report.resumeVersion}, {new Date(feedback.createdAt).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}.</>
            : 'Specific feedback on your resume, from real numbers.'}
          {preparing && report && <> Preparing feedback for version {latestVersion}…</>}
          {unreadable && report && <> <Unreadable version={latestVersion} /></>}
        </p>
      </div>

      {!report && (
        <div className="card p-5 text-sm text-dim !rounded-2xl">
          {preparing
            ? `Your feedback for resume version ${latestVersion} is being prepared — it appears here by itself in about a minute.`
            : unreadable
              ? <Unreadable version={latestVersion} />
              : <>Upload your resume on <Link to="/candidate/resume" className="text-cyan hover:underline">My Resume</Link> — your feedback appears here a minute after it is read.</>}
        </div>
      )}

      {report && (
        <>
          <Delta delta={report.delta} />
          <Matches matches={report.matches} />
          <Checklist checks={report.checks} />
          <Suggestions suggestions={report.suggestions} />
        </>
      )}
    </div>
  )
}

function Unreadable({ version }) {
  return (
    <>Resume version {version} could not be read, so it has no feedback —{' '}
      <Link to="/candidate/resume" className="text-cyan hover:underline">try that file again on My Resume</Link>.</>
  )
}

function Delta({ delta }) {
  if (!delta || delta.previousVersion == null) {
    return <p className="card p-4 text-sm text-dim !rounded-2xl">Your first report — upload an improved resume to see what changed.</p>
  }
  const nothing = !delta.improvements.length && !delta.setbacks.length
  return (
    <section data-testid="delta" className={`card space-y-2 p-5 !rounded-2xl ${delta.positive ? 'ring-1 ring-emerald-400/30' : ''}`}>
      <h2 className="flex items-center gap-2 font-medium">
        {delta.positive ? <TrendingUp size={16} className="text-emerald-300" /> : <TrendingDown size={16} className="text-dim" />}
        Since resume version {delta.previousVersion}
      </h2>
      {nothing && <p className="text-sm text-dim">No real change in the numbers.</p>}
      <ul className="space-y-1 text-sm">
        {delta.improvements.map((line) => <li key={line} className="text-emerald-300">▲ {line}</li>)}
        {delta.setbacks.map((line) => <li key={line} className="text-rose-300">▼ {line}</li>)}
      </ul>
    </section>
  )
}

function Matches({ matches }) {
  return (
    <section className="card space-y-3 p-5 !rounded-2xl">
      <h2 className="flex items-center gap-2 font-medium"><Target size={16} className="text-cyan" /> Your best open jobs</h2>
      {!matches.length && <p className="text-sm text-dim">No open jobs right now.</p>}
      <ul className="space-y-3">
        {matches.map((match) => (
          <li key={match.jobId} className="space-y-1.5 text-sm">
            <div className="flex items-center justify-between gap-3">
              <span className="min-w-0 truncate">{match.title}</span>
              <span className="shrink-0 tabular-nums text-dim">{match.score.toFixed(1)}%</span>
            </div>
            <div className="flex flex-wrap gap-1.5 text-xs">
              {match.missingMustHaves.map((skill) => (
                <span key={skill} className="rounded-md bg-rose-400/10 px-1.5 py-0.5 text-rose-300 ring-1 ring-rose-400/20">missing {skill}</span>
              ))}
              {match.weakAreas.map((area) => (
                <span key={area} className="rounded-md bg-white/5 px-1.5 py-0.5 text-dim ring-1 ring-white/10">weak: {area}</span>
              ))}
              {!match.missingMustHaves.length && !match.weakAreas.length && <span className="text-emerald-300">no gaps</span>}
            </div>
          </li>
        ))}
      </ul>
    </section>
  )
}

function Checklist({ checks }) {
  return (
    <section data-testid="checks" className="card space-y-3 p-5 !rounded-2xl">
      <h2 className="flex items-center gap-2 font-medium">
        <Sparkles size={16} className="text-cyan" /> Quality checks
        <span className="text-sm font-normal text-dim">{checks.passed} of {checks.total} passed</span>
      </h2>
      <ul className="space-y-2 text-sm">
        {checks.items.map((check) => (
          <li key={check.id} className="flex items-start gap-2">
            {check.passed
              ? <CheckCircle2 size={16} className="mt-0.5 shrink-0 text-emerald-300" />
              : <XCircle size={16} className="mt-0.5 shrink-0 text-rose-300" />}
            <span className="min-w-0"><span className="font-medium">{check.label}.</span> <span className="text-dim">{check.finding}</span></span>
          </li>
        ))}
      </ul>
    </section>
  )
}

function Suggestions({ suggestions }) {
  return (
    <section data-testid="suggestions" className="card space-y-3 p-5 !rounded-2xl">
      <h2 className="flex items-center gap-2 font-medium"><Lightbulb size={16} className="text-marigold" /> Suggestions</h2>
      {suggestions.source === 'llm' && (
        <ol className="list-decimal space-y-1.5 pl-5 text-sm">
          {suggestions.items.map((item) => <li key={item}>{item}</li>)}
        </ol>
      )}
      {suggestions.source === 'daily-cap' && <p className="text-sm text-dim">You reached today's limit for written suggestions — they come back tomorrow. The checks above are up to date.</p>}
      {suggestions.source === 'unavailable' && <p className="text-sm text-dim">Written suggestions could not be made this time — the checks above are up to date.</p>}
      {suggestions.source === 'llm' && <p className="text-[11px] text-dim/70">Written by an AI from the numbers above only — it never sees your resume text.</p>}
    </section>
  )
}
