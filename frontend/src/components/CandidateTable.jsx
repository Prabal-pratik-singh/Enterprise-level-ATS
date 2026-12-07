import { useEffect, useState } from 'react'
import Avatar from './Avatar'
import ScoreBars from './ScoreBars'
import StatusChip from './StatusChip'
import { ShieldAlert } from 'lucide-react'
import { FLAG_THRESHOLD, flagMeta, flagsOf, pts } from '../lib/fraud'

/**
 * The ranked candidates table, shared by the per-job page and the
 * all-candidates view (which adds the Job column via showJob).
 */
const STEP = 100 // rows drawn at a time — 10K table rows at once would freeze the browser

export default function CandidateTable({ rows, freshIds = new Set(), onSelect, showJob = false, emptyMessage }) {
  // every row is loaded (search and filters see everyone); only the DRAWING is chunked
  const [limit, setLimit] = useState(STEP)
  useEffect(() => setLimit(STEP), [emptyMessage]) // a new filter/search starts from the top again
  const shown = rows.slice(0, limit)
  const hidden = rows.length - shown.length

  return (
    <div className="card overflow-x-auto !rounded-2xl">   {/* phones: fewer columns; anything wider still scrolls */}
      <table className="w-full text-sm">
        <thead className="text-left text-[11px] uppercase tracking-wider text-dim">
          <tr className="border-b border-white/10 bg-white/5">
            <th className="hidden w-10 px-4 py-3 font-medium sm:table-cell">#</th>
            <th className="px-3 py-3 font-medium sm:px-4">Candidate</th>
            {showJob && <th className="hidden w-44 px-4 py-3 font-medium lg:table-cell">Job</th>}
            <th className="w-16 px-3 py-3 font-medium sm:w-20 sm:px-4">Score</th>
            <th className="hidden w-44 px-4 py-3 font-medium md:table-cell">Breakdown</th>
            <th className="hidden w-28 px-4 py-3 font-medium md:table-cell">Experience</th>
            <th className="w-28 px-3 py-3 font-medium sm:w-32 sm:px-4">Status</th>
          </tr>
        </thead>
        <tbody>
          {shown.map((row, index) => (
            <tr key={row.applicationId}
                onClick={() => onSelect(row.applicationId)}
                className={`cursor-pointer border-t border-white/5 transition hover:bg-white/5
                            ${freshIds.has(row.applicationId) ? 'bg-marigold/10' : ''}`}>
              <td className="hidden px-4 py-3 tabular-nums text-dim sm:table-cell">{index + 1}</td>
              <td className="px-3 py-3 sm:px-4">
                <div className="flex items-center gap-3">
                  <span className="hidden sm:block"><Avatar name={row.name} size={32} /></span>
                  <div className="min-w-0 leading-tight">
                    <div className="flex items-center gap-1.5 font-medium">
                      {row.name}
                      {flagsOf(row).length > 0 && (
                        // an SVG ignores title=, so the hover hint lives on a wrapper
                        <span title={flagsOf(row).map((f) => flagMeta(f.code).label).join(' · ')}>
                          <ShieldAlert size={13}
                                       className={(row.fraudScore ?? 0) >= FLAG_THRESHOLD ? 'text-amber-300' : 'text-dim/60'} />
                        </span>
                      )}
                    </div>
                    <div className="break-all text-xs text-dim">{row.email}</div>
                    {showJob && <div className="mt-0.5 text-xs text-dim/70 lg:hidden">{row.jobTitle}</div>}
                  </div>
                </div>
              </td>
              {showJob && (
                <td className="hidden px-4 py-3 lg:table-cell">
                  <span className="line-clamp-2 text-xs text-dim">{row.jobTitle}</span>
                </td>
              )}
              <td className="px-3 py-3 sm:px-4">
                <span className={`text-lg font-semibold tabular-nums ${row.knockedOut ? 'text-rose-400' : 'text-marigold'}`}>
                  {row.finalScore != null ? Math.round(row.finalScore) : '—'}
                </span>
                {row.fraudPenalty > 0 && (
                  <span className="block text-[10px] tabular-nums text-amber-300/90"
                        title={`match ${pts(row.matchScore)} − fraud penalty ${pts(row.fraudPenalty)}`}>
                    −{pts(row.fraudPenalty)} fraud
                  </span>
                )}
                {row.rerankAdjustment != null && row.rerankAdjustment !== 0 && (
                  <span className={`block text-[10px] tabular-nums ${row.rerankAdjustment > 0 ? 'text-emerald-300' : 'text-rose-300'}`}
                        title="AI rerank: a bounded nudge (max ±10%) on the formula score">
                    AI {row.rerankAdjustment > 0 ? '+' : '−'}{Math.round(Math.abs(row.rerankAdjustment) * 100)}%
                  </span>
                )}
              </td>
              <td className="hidden px-4 py-3 md:table-cell"><ScoreBars components={row.components} compact /></td>
              <td className="hidden px-4 py-3 text-ink/80 md:table-cell">
                {row.totalExperienceMonths != null ? `${row.totalExperienceMonths} mo` : '—'}
                {row.seniority && <span className="block text-xs text-dim">{row.seniority}</span>}
              </td>
              <td className="px-3 py-3 sm:px-4"><StatusChip status={row.status} /></td>
            </tr>
          ))}
          {rows.length === 0 && (
            <tr>
              <td colSpan={showJob ? 7 : 6} className="px-4 py-10 text-center text-dim">
                {emptyMessage || 'No candidates match.'}
              </td>
            </tr>
          )}
        </tbody>
      </table>
      {hidden > 0 && (
        <div className="flex flex-wrap items-center justify-center gap-3 border-t border-white/5 px-4 py-3 text-sm">
          <span className="text-dim">Showing {shown.length} of {rows.length}</span>
          <button onClick={() => setLimit((n) => n + STEP)}
                  className="rounded-lg bg-white/5 px-3 py-1 text-ink ring-1 ring-white/10 hover:bg-white/10">
            Show {Math.min(STEP, hidden)} more
          </button>
          <button onClick={() => setLimit(rows.length)} className="text-xs text-cyan hover:underline">
            show all {rows.length}
          </button>
        </div>
      )}
    </div>
  )
}
