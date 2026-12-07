// Tiny fetch helpers — one place for paths, JSON parsing and error handling.
import { authFetch } from './auth'

async function request(path, options = {}) {
  const res = await authFetch(path, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...options.headers },
  })
  if (!res.ok) throw new Error(`${options.method || 'GET'} ${path} → HTTP ${res.status}`)
  return res.status === 204 ? null : res.json()
}

export const api = {
  jobs: () => request('/api/jobs'),
  // status (optional) narrows the list to one status, e.g. PARSE_FAILED
  candidates: (jobId, page = 0, size = 100, status = '') =>
    request(`/api/jobs/${jobId}/candidates?sort=score&page=${page}&size=${size}${status ? `&status=${status}` : ''}`),
  // EVERY candidate of a job: the API pages at max 200, so fetch page 0, learn the total,
  // then the rest a few pages at a time (a 10K load test = 50 pages) — lists, search and
  // dashboard numbers must cover everyone, not just the top 100/200
  allCandidates: async (jobId) => {
    const PAGE = 200
    const first = await request(`/api/jobs/${jobId}/candidates?sort=score&page=0&size=${PAGE}`)
    const pages = Math.ceil(first.total / PAGE)
    const items = [...first.items]
    for (let p = 1; p < pages; p += 4) {          // 4 requests in flight, in rank order
      const batch = await Promise.all(
        Array.from({ length: Math.min(4, pages - p) }, (_, k) =>
          request(`/api/jobs/${jobId}/candidates?sort=score&page=${p + k}&size=${PAGE}`)))
      batch.forEach((b) => items.push(...b.items))
    }
    return { total: first.total, items }
  },
  // Phase 8: LLM rerank of the top 50 — starts in the background, results stream over SSE
  rerank: (jobId) => request(`/api/jobs/${jobId}/rerank`, { method: 'POST' }),
  rerankStatus: (jobId) => request(`/api/jobs/${jobId}/rerank`),
  report: (applicationId) => request(`/api/candidates/${applicationId}/report`),
  decide: (applicationId, decision, reason) =>
    request(`/api/candidates/${applicationId}/decision`, {
      method: 'POST',
      body: JSON.stringify({ decision, reason }),
    }),
  // bulk upload: a placeholder candidate + application + presigned link, then the existing /complete
  intake: (jobId, filename) => request(`/api/jobs/${jobId}/intake`, { method: 'POST', body: JSON.stringify({ filename }) }),
  completeUpload: (applicationId, key) =>
    request(`/api/applications/${applicationId}/resume/complete`, { method: 'POST', body: JSON.stringify({ key }) }),
  skills: () => request('/api/skills'),
  createJob: (job) => request('/api/jobs', { method: 'POST', body: JSON.stringify(job) }),
  // Part 2 C5: may candidates who were not selected for this job see why?
  setShareFeedback: (jobId, on) => request(`/api/jobs/${jobId}/share-feedback`,
    { method: 'PUT', body: JSON.stringify({ shareFeedback: on }) }),
  reviewQueue: (jobId) => request(`/api/review-queue${jobId ? `?jobId=${jobId}` : ''}`),
  // verdict: 'CLEAR' (false alarm — penalty lifted) | 'CONFIRM' (fraud — rejected)
  fraudReview: (applicationId, verdict, reason) =>
    request(`/api/candidates/${applicationId}/fraud-review`, {
      method: 'POST',
      body: JSON.stringify({ verdict, reason }),
    }),
  // hybrid search (Phase 7): filters are applied to BOTH the keyword and the meaning search
  search: (jobId, { q = '', skills = '', minExp = '', hideFlagged = false, size = 30 } = {}) => {
    const p = new URLSearchParams({ q, size: String(size) })
    if (skills) p.set('skills', skills)
    if (minExp) p.set('minExp', minExp)
    if (hideFlagged) p.set('hideFlagged', 'true')
    return request(`/api/jobs/${jobId}/search?${p}`)
  },
  stats: (jobId) => request(`/api/stats/pipeline${jobId ? `?jobId=${jobId}` : ''}`),
  lag: () => request('/api/admin/lag'),
  // Part 2 candidate portal: the signed-in candidate's own (claimed) applications
  myApplications: () => request('/api/candidate/applications'),
  // Part 2 C2: the candidate's own profile (errors carry the server's sentence — the editor shows it)
  myProfile: () => requestExplained('/api/candidate/profile'),
  profileVersions: () => requestExplained('/api/candidate/profile/resumes'),
  profileUploadUrl: (filename) => requestExplained('/api/candidate/profile/resume/upload-url',
    { method: 'POST', body: JSON.stringify({ filename }) }),
  completeProfileUpload: (key) => requestExplained('/api/candidate/profile/resume/complete',
    { method: 'POST', body: JSON.stringify({ key }) }),
  saveProfileOverrides: (overrides) => requestExplained('/api/candidate/profile/overrides',
    { method: 'PUT', body: JSON.stringify(overrides) }),
  // Part 2 C5: open jobs with match % + eligibility, one-click apply, the application tracker
  candidateJobs: ({ q, location, minMatch } = {}) => {
    const p = new URLSearchParams()
    if (q) p.set('q', q)
    if (location) p.set('location', location)
    if (minMatch) p.set('minMatch', minMatch)
    const query = p.toString()
    return requestExplained(`/api/candidate/jobs${query ? `?${query}` : ''}`)
  },
  applyToJob: (jobId) => requestExplained(`/api/candidate/jobs/${jobId}/apply`, { method: 'POST' }),
  applicationTimeline: (applicationId) => requestExplained(`/api/candidate/applications/${applicationId}/timeline`),
  applicationFeedback: (applicationId) => requestExplained(`/api/candidate/applications/${applicationId}/feedback`),
  // Part 2 C3: the classifier's top 5 roles for the signed-in candidate's profile
  myRoles: () => requestExplained('/api/candidate/profile/roles'),
  // Part 2 C4: the latest resume feedback report
  myFeedback: () => requestExplained('/api/candidate/feedback'),
}

// Like request(), but a failure carries the server's own sentence ("start_date must not be after
// end_date") instead of a bare HTTP status — for pages where the person can act on it.
async function requestExplained(path, options = {}) {
  const res = await authFetch(path, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...options.headers },
  })
  if (!res.ok) {
    const body = await res.json().catch(() => ({}))
    throw new Error(body.message || `${options.method || 'GET'} ${path} → HTTP ${res.status}`)
  }
  return res.status === 204 ? null : res.json()
}
