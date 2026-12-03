package com.ats.candidate;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.ats.candidate.CandidateJobsService.JobView;
import com.ats.domain.Application;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import com.ats.scoring.JobRequirements;
import com.ats.scoring.ScoringEngine;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The job board with the real scoring engine and skill dictionary; only the repositories are stand-ins. */
class CandidateJobsServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SkillTaxonomy taxonomy = new SkillTaxonomy(mapper);
    private final ScoringEngine engine = new ScoringEngine();
    private final JobRepository jobs = mock(JobRepository.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ProfileViews profiles = mock(ProfileViews.class);
    private final CandidateJobsService service =
            new CandidateJobsService(jobs, applications, profiles, engine, taxonomy, mapper);

    private final UUID me = UUID.randomUUID();

    /** 72 months; java, docker, terraform, linux — no kubernetes, no kotlin. */
    private static final String SANJAY = """
            {"skills":["java","docker","terraform","linux"],
             "experience":[{"title":"DevOps Engineer","company":"X","start_date":"2020-01","current":true,
                            "description":"docker terraform linux"}],
             "education":[{"degree":"B.Tech","year":2019}],"projects":[],"certifications":[],
             "derived":{"total_experience_months":72,"completeness":0.9}}""";

    /** A fresher: no experience at all. */
    private static final String FRESHER = """
            {"skills":["java","docker"],"experience":[],
             "education":[{"degree":"B.Tech","year":2026}],"projects":[],"certifications":[],
             "derived":{"total_experience_months":0,"completeness":0.7}}""";

    private final Job backend = job("Backend Engineer", "Bengaluru", """
            {"must_have":["java","docker"],"nice_to_have":["linux"],"min_exp_months":24,"fresher_friendly":false}""");
    private final Job devops = job("DevOps Engineer", "Remote", """
            {"must_have":["docker","kubernetes","terraform"],"nice_to_have":["aws"],
             "min_exp_months":36,"fresher_friendly":false}""");
    private final Job android = job("Android Developer", "Remote", """
            {"must_have":["kotlin","android"],"min_exp_months":24,"fresher_friendly":false}""");
    private final Job filled = closed(job("Python Backend Engineer (position filled)", "Remote", """
            {"must_have":["python"],"min_exp_months":24,"fresher_friendly":false}"""));

    private static Job job(String title, String location, String requirements) {
        return new Job(title, null, requirements, location);
    }

    private static Job closed(Job job) {
        ReflectionTestUtils.setField(job, "status", "CLOSED");
        return job;
    }

    private void givenProfile(String json) throws Exception {
        when(profiles.viewOf(me)).thenReturn(new ProfileViews.ProfileView(null,
                json == null ? null : mapper.readTree(json), mapper.createObjectNode(), null, false, null));
    }

    private static JobView byTitle(List<JobView> list, String title) {
        return list.stream().filter(view -> view.title().equals(title)).findFirst().orElseThrow();
    }

    @BeforeEach
    void someJobsExist() {
        when(jobs.findAll()).thenReturn(List.of(android, filled, devops, backend));
        when(applications.findAllOwnedBy(me)).thenReturn(List.of());
    }

    @Test
    void closedJobsAreNeverListed() throws Exception {
        givenProfile(SANJAY);

        assertThat(service.list(me, null, null, null)).extracting(JobView::title)
                .containsExactlyInAnyOrder("Backend Engineer", "DevOps Engineer", "Android Developer");
    }

    @Test
    void bestMatchComesFirstAndIsTheEnginesOwnNumber() throws Exception {
        givenProfile(SANJAY);

        List<JobView> list = service.list(me, null, null, null);

        assertThat(list).extracting(JobView::title)
                .containsExactly("Backend Engineer", "DevOps Engineer", "Android Developer");
        // exactly what the matcher stores for a recruiter, scoring the same profile against the same job
        double recruiterSees = engine.score(mapper.readTree(SANJAY),
                JobRequirements.parse(mapper.readTree(devops.getRequirements()), taxonomy), YearMonth.now()).finalScore();
        assertThat(list.get(1).matchPercent()).isEqualTo(recruiterSees);
        assertThat(list.get(1).why()).contains("MISSING must-have: kubernetes");
    }

    @Test
    void eachJobSaysHowEligibleTheCandidateIs() throws Exception {
        givenProfile(SANJAY);

        List<JobView> list = service.list(me, null, null, null);

        assertThat(byTitle(list, "Backend Engineer").eligibility().level()).isEqualTo(Eligibility.Level.ELIGIBLE);
        Eligibility devopsFit = byTitle(list, "DevOps Engineer").eligibility();
        assertThat(devopsFit.level()).isEqualTo(Eligibility.Level.PARTLY);
        assertThat(devopsFit.missingMustHaves()).containsExactly("kubernetes");
        assertThat(devopsFit.experience()).isEqualTo(new Eligibility.Experience(72, 36));
    }

    @Test
    void farBelowTheExperienceBarIsNotYetButStillListed() throws Exception {
        givenProfile(FRESHER);

        JobView backendView = byTitle(service.list(me, null, null, null), "Backend Engineer");

        assertThat(backendView.eligibility().level()).isEqualTo(Eligibility.Level.NOT_YET);
        assertThat(backendView.eligibility().summary()).contains("at least 12").contains("you have 0");
        assertThat(backendView.matchPercent()).isLessThanOrEqualTo(15.0);   // the engine's knock-out
    }

    @Test
    void filtersNarrowTheList() throws Exception {
        givenProfile(SANJAY);

        assertThat(service.list(me, "ENGINEER", null, null)).extracting(JobView::title)     // title, any case
                .containsExactly("Backend Engineer", "DevOps Engineer");
        assertThat(service.list(me, null, "remote", null)).extracting(JobView::title)       // whole location, any case
                .containsExactly("DevOps Engineer", "Android Developer");
        assertThat(service.list(me, null, null, 40.0)).extracting(JobView::title)           // drops low matches
                .containsExactly("Backend Engineer", "DevOps Engineer");
    }

    @Test
    void jobsAlreadyAppliedToAreMarked() throws Exception {
        givenProfile(SANJAY);
        when(applications.findAllOwnedBy(me)).thenReturn(List.of(new Application(devops.getId(), UUID.randomUUID())));

        assertThat(service.list(me, null, null, null)).extracting(JobView::title, JobView::applied)
                .containsExactly(tuple("Backend Engineer", false), tuple("DevOps Engineer", true),
                        tuple("Android Developer", false));
    }

    @Test
    void withoutAResumeTheJobsAreListedWithoutAMatch() throws Exception {
        givenProfile(null);

        List<JobView> list = service.list(me, null, null, null);

        assertThat(list).extracting(JobView::title)   // nothing to rank by yet: alphabetical
                .containsExactly("Android Developer", "Backend Engineer", "DevOps Engineer");
        assertThat(list).allSatisfy(view -> {
            assertThat(view.matchPercent()).isNull();
            assertThat(view.eligibility()).isNull();
            assertThat(view.why()).containsExactly("Upload your resume to see your match.");
        });
        assertThat(service.list(me, null, null, 50.0)).isEmpty();   // no match to filter on
    }

    @Test
    void springCanBuildItWithTheSharedEngine() {
        // the engine moved to ats-common and every service finds it by component scan (all scan com.ats):
        // prove that wiring works, the way a second SkillTaxonomy constructor once broke startup
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ObjectMapper.class);
            context.registerBean(JobRepository.class, () -> jobs);
            context.registerBean(ApplicationRepository.class, () -> applications);
            context.registerBean(ProfileViews.class, () -> profiles);
            context.scan("com.ats.scoring");
            context.register(SkillTaxonomy.class, CandidateJobsService.class);
            context.refresh();

            assertThat(context.getBean(CandidateJobsService.class)).isNotNull();
            assertThat(context.getBean(ScoringEngine.class)).isNotNull();
        }
    }
}
