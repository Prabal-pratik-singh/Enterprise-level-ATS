import { useEffect, useState } from 'react'
import { Compass } from 'lucide-react'
import { api } from '../api'

/**
 * Roles you fit (C3): the classifier's top 5 for this profile, best first. Open a role to see the
 * skills you have for it and the core skills it still misses.
 */
export default function RolesCard() {
  const [roles, setRoles] = useState(undefined)   // undefined = loading, null = could not load
  const [open, setOpen] = useState(null)          // the role whose skills are shown

  useEffect(() => { api.myRoles().then(setRoles).catch(() => setRoles(null)) }, [])
  if (roles === undefined) return null

  return (
    <section data-testid="roles" className="card p-5 !rounded-2xl">
      <div className="mb-3 flex items-center gap-2">
        <Compass size={16} className="text-cyan" />
        <h2 className="font-medium">Roles you fit</h2>
      </div>
      {roles === null && <p className="text-sm text-rose-400">Could not load your roles — try again later.</p>}
      {roles?.length === 0 && <p className="text-sm text-dim">Your roles appear here once your resume has been read.</p>}
      {roles?.length > 0 && (
        <>
          <ul className="space-y-2">
            {roles.map((role) => {
              const percent = Math.round(role.fit * 100)
              const isOpen = open === role.roleId
              return (
                <li key={role.roleId}>
                  <button onClick={() => setOpen(isOpen ? null : role.roleId)} aria-expanded={isOpen}
                          className="grid w-full grid-cols-[minmax(0,10rem)_1fr_3rem] items-center gap-3 text-left text-sm">
                    <span className="truncate">{role.role}</span>
                    <span className="h-2 overflow-hidden rounded-full bg-white/10">
                      <span className="block h-full rounded-full bg-gradient-to-r from-violet to-cyan" style={{ width: `${percent}%` }} />
                    </span>
                    <span className="text-right tabular-nums text-dim">{percent}%</span>
                  </button>
                  {isOpen && <RoleSkills evidence={role.evidence} />}
                </li>
              )
            })}
          </ul>
          <p className="mt-3 text-[11px] text-dim/70">
            60% from the skills on your profile, 40% from how close your resume reads to the role. Tap a role for details.
          </p>
        </>
      )}
    </section>
  )
}

function RoleSkills({ evidence }) {
  const have = [...(evidence.matchedCore || []), ...(evidence.matchedSupporting || [])]
  const missing = evidence.missingCore || []
  return (
    <div className="mt-2 space-y-2 rounded-xl bg-white/5 p-3 text-xs">
      {have.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-dim">You have:</span>
          {have.map((skill) => (
            <span key={skill} className="rounded-md bg-emerald-400/10 px-1.5 py-0.5 text-emerald-300 ring-1 ring-emerald-400/20">{skill}</span>
          ))}
        </div>
      )}
      {missing.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-dim">Core skills to add:</span>
          {missing.map((skill) => (
            <span key={skill} className="rounded-md bg-rose-400/10 px-1.5 py-0.5 text-rose-300 ring-1 ring-rose-400/20">{skill}</span>
          ))}
        </div>
      )}
      {!have.length && !missing.length && <p className="text-dim">No skills listed for this role.</p>}
      {evidence.skillsOnly && <p className="text-dim">Based on your skills only for now.</p>}
    </div>
  )
}
