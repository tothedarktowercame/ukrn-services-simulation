# Customer journeys: what UKRN-S training is like to be on the receiving end of

*Companion to UKRN_WP_draft_v11.md, drawn from the v2 trajectory CSVs in `notebooks/`.*

The simulation tracks each institution along (D, A) — D being the throughput / delivery side built up from training T1 counts, A being the legitimation side built up from NPT activation, integration, and appraisal. Together they place an institution in one of four operational modes (multiplied, absorbed, latent, mismatch). A "trajectory" is one institution's quarter-by-quarter walk through that space over the five-year horizon. A "customer journey" is the same walk rendered as *what shows up in the institution's working week* — meetings, documents, decisions, the things people would point at if asked "what changed?"

Each table below pairs the facts pulled from `v2_headline_trajectories.csv` (or the relevant lesion CSV) with a narrative reading of those facts, anchored to substrate vocabulary (capability `observable-signs`, priority categories, competitor clusters) so the narrative does not drift away from the model.

**Time anchor.** Tick 0 = 2026 Q3 (programme start). Each year-end snapshot reports state after 4 quarter-ticks of dynamics: Y1 end = tick 4 (2027 Q3), Y5 end = tick 20 (2031 Q3). The single "paused" tick that appears at tick 1 in every trajectory is the engagement gate firing on the starting state before UKRN-S capabilities have come online; it is a model artefact, not a feature of any particular institution.

---

## Journey 1 — FG1-P1, high band, baseline: compounding multiplied

*Profile: clinical academic/trainer; colleagues, existing teaching structures, co-delivery already in place at start.*

| Field | Value |
|---|---|
| Band | High |
| Starting (D, A) → mode | (0.72, 0.63) multiplied |
| Final (D, A) → mode | (0.87, 0.61) multiplied |
| Active ticks | 19 / 20 |
| Headline | The success story: starts above both thresholds, never leaves multiplied, gains 0.15 in delivery capacity over five years |

| Facts (from trajectory CSV) | What it's like for them |
|---|---|
| **Y1 end (tick 4):** D 0.76, A 0.64. Multiplied throughout. 3 active ticks billed. | Year 1 looks like another delivery year on top of an already-running one. The training manager runs sessions through the existing co-delivery network; the institution's open-research lead can name the cohort and point to a job description that includes "open research" — `role-ownership-or` at depth 2. The work feels continuous with what was already happening under ORP. |
| **Y2 end (tick 8):** D 0.80, A 0.64. Multiplied. 7 active ticks. | The cross-institutional-analysis output starts landing. The institution receives benchmarking back: where its T1 throughput sits against peers, where its retention drops off. Internally this becomes a slide in a deputy PVC briefing; the local evaluation loop (`in-flight-eval-loops-inst`) goes from informal to something that has a name. |
| **Y3 end (tick 12):** D 0.83, A 0.62. Multiplied. 11 active ticks. | Year 3 is when the institution starts being asked to *contribute* rather than just receive. The Evaluator's pattern-induction work cites their delivery patterns. People around the institution start saying "we have a reputation for this." The reward-recognition policy update lands in the PDR template. |
| **Y4 end (tick 16):** D 0.85, A 0.62. Multiplied. 15 active ticks. | OSMI/UUK relationship work translates into a sector-facing commitment the institution gets named in. REF case studies start drawing on the comparative work UKRN-S produced. Counterfactual: had they gone with in-house provision, they would have had the throughput but not the comparative frame — and no external citation of the work. |
| **Y5 end (tick 20):** D 0.87, A 0.61. Multiplied. 19 active ticks. | Five years in, "open research training" is no longer a programme — it is part of how the institution describes its research-quality offer. Onboarding for new academics references it. The integrated_value is the highest in the population: 19 active quarters. |

---

## Journey 2 — SYN4, middle band, baseline: latent unlocks into multiplied

*Profile: synthetic mid-band institution; legitimation present at start, delivery side not yet.*

| Field | Value |
|---|---|
| Band | Middle |
| Starting (D, A) → mode | (0.46, 0.64) latent |
| Final (D, A) → mode | (0.67, 0.65) multiplied |
| Active ticks | 19 / 20 |
| Headline | The unlock story: starts below the D threshold but above the A threshold; crosses into multiplied by tick 5 and stays there |

| Facts (from trajectory CSV) | What it's like for them |
|---|---|
| **Y1 end (tick 4):** D 0.50, A 0.64. Still latent. 3 active ticks. | Year 1 is the strange year. Senior leadership is bought in (the strategy doc names open research; the named senior sponsor is on the agenda) but actual delivered training is still thin on the ground. People in the institution can talk about it but few have been through it. The PVC asks for a slide; the librarian doesn't yet have the slide to give. |
| **Y2 end (tick 8):** D 0.56, A 0.63. Multiplied (crossed at tick 5). 7 active ticks. | The crossover happens early in Year 2 — enough trainees have been through the UKRN-S cohort that the throughput threshold is met. From this quarter onwards the institution is in the same operational mode as the high-band peers, just at lower absolute D. It feels like things finally clicked. |
| **Y3 end (tick 12):** D 0.60, A 0.64. Multiplied. 11 active ticks. | Cross-institutional analysis confirms what they suspected: their trainee retention is competitive with much larger institutions. They start being asked to host a peer learning visit. The `in-flight-eval-loops-inst` capability comes online — they now have a service-change traceback document. |
| **Y4 end (tick 16):** D 0.64, A 0.65. Multiplied. 15 active ticks. | Reward and recognition gets a policy update that names open research; PDR templates carry a line on it. Counterfactual: had they bought from a generic external provider, the throughput would have arrived but the legitimation already present would have been spent on something less differentiated. Here, the differentiation compounds. |
| **Y5 end (tick 20):** D 0.67, A 0.65. Multiplied. 19 active ticks. | The five-year report from the institution reads like a "we changed how we do this" narrative rather than "we participated in a programme." The thing that unlocked it was time — they had the legitimacy, they needed the delivery muscle to grow into it. |

---

## Journey 3 — FG3-B, high band, baseline: quiet absorbed

*Profile: library team, researcher-facing; faculty relationships but no unified structure at start.*

| Field | Value |
|---|---|
| Band | High |
| Starting (D, A) → mode | (0.69, 0.47) absorbed |
| Final (D, A) → mode | (0.83, 0.49) absorbed |
| Active ticks | 19 / 20 |
| Headline | The quiet-competence story: builds significant delivery capacity but A never crosses the legitimation threshold. Practice lives in the team, not in the institution. |

| Facts (from trajectory CSV) | What it's like for them |
|---|---|
| **Y1 end (tick 4):** D 0.72, A 0.47. Absorbed. 3 active ticks. | Year 1 is busy. The library team runs sessions; researchers attend; satisfaction scores are good. But upstairs the strategy document doesn't yet mention open research, and the named senior sponsor isn't there yet — `leadership-support` stays at 0. The work happens; the institution doesn't *recognise* it. |
| **Y2 end (tick 8):** D 0.76, A 0.46. Absorbed. 7 active ticks. | A pattern that will recur all five years: throughput grows; appraisal signals stay flat. Researchers come back from training and use the skills, but their PDR conversation still doesn't carry a prompt for open research. The team starts to feel like they are doing the work and the institution is on a different timetable. |
| **Y3 end (tick 12):** D 0.79, A 0.47. Absorbed. 11 active ticks. | Cross-institutional analysis lands and shows the team's throughput is strong. They take this to the PVC's office. The conversation is polite but the strategy doc still doesn't get updated. The team's own evaluation loop is mature — `in-flight-eval-loops-inst` at depth 2 — but the institutional capabilities around it have not caught up. |
| **Y4 end (tick 16):** D 0.81, A 0.47. Absorbed. 15 active ticks. | Counterfactual: in-house provision would have looked identical from the outside — sessions running, attendance counts good. The differentiation UKRN-S provides (the comparative frame) is being used by the team but not yet *consumed* by the rest of the institution. This is the dangerous mode: the practice depends on the team continuing to exist. |
| **Y5 end (tick 20):** D 0.83, A 0.49. Absorbed. 19 active ticks. | Five years in, the team has built something real. Throughput is high; the materials are good; the cohort is loyal. But if the team disbanded tomorrow, the practice would not survive the institution. The companion paper's word for this is "absorbed" — and the worry that "the practice will not outlast the trainer" is exactly what this trajectory looks like. |

---

## Journey 4 — FG3-A, tail band, baseline: stuck in mismatch

*Profile: scholarly comms librarian; solo, institution unsure about open research, new to role.*

| Field | Value |
|---|---|
| Band | Thin |
| Starting (D, A) → mode | (0.00, 0.15) mismatch |
| Final (D, A) → mode | (0.00, 0.22) mismatch |
| Active ticks | 19 / 20 |
| Headline | The frustration story: the institution participates and accumulates a slow A-side rise, but D never moves. Reachability is the binding constraint. |

| Facts (from trajectory CSV) | What it's like for them |
|---|---|
| **Y1 end (tick 4):** D 0.00, A 0.15. Mismatch. 3 active ticks. | The librarian attends the UKRN-S events. She comes back with materials, makes a folder, sends a couple of emails. Almost nobody opens them. T1 throughput at the institution stays at zero — there is no critical mass of trained colleagues to deliver onward. |
| **Y2 end (tick 8):** D 0.00, A 0.16. Mismatch. 7 active ticks. | Year 2 brings small wins: a conversation with a PI who is curious; an invitation to a faculty meeting where she gets ten minutes. The A-side rises by a single percentage point. From inside, this feels like progress; from the model's view it is well below the legitimation threshold. |
| **Y3 end (tick 12):** D 0.00, A 0.14. Mismatch. 11 active ticks. | Cross-institutional analysis arrives and is genuinely useful to her — she now has comparative numbers to put in front of the PVC. But she doesn't have the role authority or the resource to convert those numbers into local action. `role-ownership-or` would need to go to depth 2 (role plus budget) for that, and it doesn't. |
| **Y4 end (tick 16):** D 0.00, A 0.20. Mismatch. 15 active ticks. | The slow A-side climb continues — `reward-recognition` doesn't update but `leadership-support` flickers on at depth 1 (a sentence in the strategy doc). Counterfactual: under in-house provision she would have nothing — no comparative frame, no peer cohort. The UKRN-S relationship is the *only* differentiated thing she has, even if it doesn't move the needle locally. |
| **Y5 end (tick 20):** D 0.00, A 0.22. Mismatch. 19 active ticks. | Five years in, the institution is structurally beyond the design's reach within this horizon. The librarian has built a thin legitimation layer that didn't exist before — but the design names this constraint rather than claiming to dissolve it. This trajectory is what the paper's "reach floor" looks like from inside. |

---

## Journey 5 — SYN1, high band, cash-strapped lesion: budget-exhaust at Y4

*Profile: synthetic high-band institution; same starting state as FG3-C, run under the gaussian-tails lesion where budget replenishment is unreliable.*

| Field | Value |
|---|---|
| Band | High |
| Starting (D, A) → mode | (0.71, 0.58) multiplied |
| Final (D, A) → mode | (0.83, 0.62) multiplied |
| Active ticks | 14 / 20 |
| Headline | The warning story: four years of compounding gains, then the budget runs out at tick 15 (2030 Q2) and engagement truncates. The trajectory ends in :multiplied but :truncated. |

| Facts (from trajectory CSV) | What it's like for them |
|---|---|
| **Y1 end (tick 4):** D 0.74, A 0.61. Multiplied. 3 active ticks. | Indistinguishable from a baseline high-band trajectory. The institution is running training, contributing to evaluation conversations, building its open-research narrative. Internal procurement signs off on the year-2 commitment. |
| **Y2 end (tick 8):** D 0.79, A 0.61. Multiplied. 7 active ticks. | Cross-institutional analysis lands; they use it. The relationship feels established. The budget line is renewed, though the finance director notes it is being pressed by other strategic asks. |
| **Y3 end (tick 12):** D 0.81, A 0.62. Multiplied. 11 active ticks. | Year 3 is when the compounding really shows: T1 throughput up significantly on Y1, REF case studies referencing the comparative work. From the inside this is the high-water mark. The reward-recognition policy is in revision. |
| **Y4 mid (tick 14):** D 0.82, A 0.63. Multiplied. 13 active ticks. | The last fully-active quarter. The training manager submits the renewal paperwork. Internally, a competing strategic priority (a new EDI commitment, a REF data investment) eats the discretionary line that funded the UKRN-S engagement. |
| **Y4 end (tick 16) → Y5 end (tick 20):** D frozen at 0.83, A drifts around 0.62. Status: **truncated, budget-exhaust** at tick 15. | The moment of truncation looks unremarkable from the institution's daily operations — the training manager carries on, the materials are still on the shelf, the cohort still exists. What stops is the *engagement* with UKRN-S: no new cohort signed up, no further benchmarking, no further evaluation visits. By Y5 end the institution still looks "multiplied" in mode terms — but it is multiplying off the stock it built in years 1–4, not the flow. The counterfactual question this surfaces: how much of what they "have" depends on the relationship continuing? |

---

## What the five together say about demand

Read across the journeys, the demand signal is not uniform — it is differentiated by what mode the institution sits in and how durable that mode is:

- **Multiplied / compounding** (FG1-P1, SYN4 post-crossover): demand is reinforcing — each year's benefit makes the next year's engagement easier to justify internally. Renewal is unconditional within the horizon.
- **Multiplied but at risk** (SYN1 cash-strapped): demand is real and the value delivered is high, but the institutional budget infrastructure that converts demand into engagement is fragile. The warning the trajectory issues is to the *funding model*, not to the value proposition.
- **Absorbed** (FG3-B): demand from the *team* is real and durable; demand from the *institution* is shallow. This is where the design's "indirect" levers (sector translation, OSMI/UUK relationships, reward-recognition policy) have to do the work to convert team-level into institutional-level demand.
- **Mismatch** (FG3-A): demand exists at the level of one motivated individual but cannot be converted into delivery without prior structural work. The design names this constraint and does not promise to dissolve it inside five years.
- **Latent → multiplied** (SYN4): the demand profile shifts during the engagement. The first 4–5 quarters look unrewarding from the outside (legitimation rising, no throughput); then the unlock happens. UKRN-S has to be patient with this archetype, and the institution has to keep its A-side propped up while D catches up.

Aggregated across the population, the demand integral (Σ ticks active × benefit-density-per-tick) is the quantitative companion to these narratives. The journeys say what generates the integral; the integral says how much of it there is.

---

## Customer problems and how UKRN-S addresses them

The journeys above describe what the simulation says happens. This section asks the inverse: what the institution would say it was trying to fix, and what UKRN-S offers in response. The two columns are intended to read independently. The left column is a customer-voice problem statement that an open-research lead might recognise without ever having seen this paper or its simulation. The right column is a design-response statement that describes what UKRN-S does, role by role, without needing the customer-problem framing to make sense. The interest is in the pairing — that the design choices that make UKRN-S operationally coherent are the same choices that make it commercially coherent.

### Problem 1 — The comparative blind spot

*Stage signature: multiplied. The customer is already running training competently; what they lack is a sector-scale frame to read their own performance against.*

| Customer problem | How UKRN-S solves it |
|---|---|
| "I am running open-research training and I have no robust way of knowing whether I am doing it well by sector standards. My attendance numbers are good and my cohort is loyal, but my senior leadership keeps asking how we compare to peer institutions, and I can only answer with anecdotes and a couple of conference conversations. The risk I am carrying is that we look excellent from the inside and middling from the outside, and find out too late to do anything about it. I do not have the time or the data-access to build a sector-wide comparative frame myself, and I am not sure I would believe one built by a single consultancy." | The Evaluator role produces routine cross-institutional analysis: anonymised throughput, retention, and outcome comparisons across the network, delivered quarterly rather than at end-of-programme. The pattern-induction work then surfaces *why* trajectories differ — which institutional conditions correlate with which outcomes — so the customer receives not only their own position but a generalisable reading of the patterns that position sits inside. Because the analysis is run at sector scale rather than commissioned per-institution, no individual institution is paying for the comparative frame on its own; because it is operated by a body whose remit is the sector rather than its own institutional brand, the comparison carries a different kind of authority than an internally-produced benchmarking exercise. |

### Problem 2 — The strategy-to-delivery gap

*Stage signature: latent. The institution has the legitimacy, the leadership endorsement, the strategy text — but no one is yet delivering at the scale the commitment implies.*

| Customer problem | How UKRN-S solves it |
|---|---|
| "Our strategy document names open research as a priority. Our deputy PVC has been named as senior sponsor and is publicly behind it. But on the ground, the actual training is thin: a handful of seminars, no real cohort, no curriculum, no plan for how we get from one good session to fifty trained colleagues across three faculties. We need to convert a stated commitment into a delivery muscle, and we do not have the headcount or the specialist expertise to recruit and run a full programme team ourselves — nor would it be sensible to, given that other institutions are doing the same thing in parallel." | The Training Manager role runs sustained, network-scale delivery, so the customer attaches to an operating training programme rather than building one. Topic-faceted specialism means the offer can be matched to where the institution wants its first cohort — FAIR data for research-support colleagues, preregistration for early-career researchers, reproducibility methods for STEM postgraduates, qualitative methods for AHSS contexts. The verification harness produces evidence that the delivery worked, calibrated against sector-comparable outcomes, so the leadership endorsement that prompted the engagement has something concrete to be re-justified against in the next budget cycle. The customer is not buying content; they are renting a working delivery operation while their own muscle grows. |

### Problem 3 — The legitimacy gap

*Stage signature: absorbed. A team inside the institution is delivering competently; the rest of the institution treats it as someone else's concern.*

| Customer problem | How UKRN-S solves it |
|---|---|
| "We are running this. Our cohort is loyal. Researchers come back from training and use what they have learned. But our PDR template does not ask about open research. Our strategy document does not mention it. When we take the work to the PVC's office the conversation is polite and nothing in the surrounding institutional fabric actually changes. The practice we have built depends on our team continuing to exist, which in turn depends on a single discretionary line in next year's budget surviving whatever competing priority arrives. We do not need more training delivered to us — we need the institutional layer above us to recognise the training that is already happening, and we cannot create that recognition from inside our own team." | The Convener role works at sector level: OSMI/UUK relationships, REF cycle alignment, sector-facing commitments the institution can be cited in. External recognition is the lever that converts the absorbed mode, because the institutional layer above the delivering team responds to sector signals more readily than to internal advocacy from the team itself. UKRN-S' sector-translation output gives the team something to put in front of the PVC that the PVC's peer institutions are also responding to — a published comparative landscape, an OSMI-recognised indicator, a REF-cycle relevance note. The team did not become more legitimate; the surrounding sector conversation moved in a way that makes the team's existing work legible to its own leadership. |

### Problem 4 — The isolation problem

*Stage signature: mismatch. One motivated individual at an institution that has not yet decided what to do about open research, with little local infrastructure to draw on.*

| Customer problem | How UKRN-S solves it |
|---|---|
| "I am the only person at my institution working on this. I attend the events, I take the materials back, I send the emails. Almost nobody opens them. The institution thinks of the library as 'books' and is not sure who is supposed to handle open research; whatever I do is solo. I am losing confidence that I am doing the right thing, my line manager is not sure either, and I have no way of telling whether the brief I have been given is unusual, common, or invented. What I need is not more training content; I need to be part of something." | The Institutional Leads exchange assembles cross-institutional peer cohorts — explicitly grouping the *only-one-at-my-institution* roles across the network so each member discovers they sit inside a UK-wide community of equivalents rather than at a local anomaly. The peer cohort's existence is itself the artefact the customer needs: it converts the line-manager conversation from "you have an obscure brief" to "you sit inside a national network whose members are doing exactly this." The Researcher-Advisor's pattern-induction work surfaces what other institutions in this position have managed to do despite the constraint — small wins that travel, framings that have unlocked PVC conversations elsewhere — so the customer also receives a stock of moves they can try locally without first having to invent them. |

### Problem 5 — The procurement-grade evidence gap

*Stage signature: any mode under budget stress. The institution has been a satisfied customer, but the form of the evidence available to it does not survive contact with the finance director.*

| Customer problem | How UKRN-S solves it |
|---|---|
| "We loved this engagement. The training was good, the cohort was happy, our open-research lead used the outputs in their own work. Then at renewal time the discretionary line got squeezed by a competing strategic priority — a REF data investment, a new EDI commitment, whatever it was that year — and we could not make the ROI case in the form the finance director needed. Satisfaction reports are not the evidence form a procurement conversation runs on. We need outcomes that show up in the institution's own strategic instruments (REF planning, research-culture indicators, sector benchmarks), not testimony that lives only in our internal post-event surveys." | The Researcher-Advisor role builds and maintains the verification harness — outcome-level evidence rather than satisfaction-level evidence — and the indicators-track-operationalisation capability surfaces that evidence in the same form sector bodies already use. The REF-cycle alignment work translates the engagement's outputs into the procurement language the institution already uses for REF-relevant investments, so the renewal conversation runs on a "this is a REF-readiness investment with a sector-recognised indicator attached" footing rather than on a "the cohort was happy" footing. The customer is not buying better evidence after the fact; they are buying evidence in the right form from the start, generated by the same operation that delivers the training. |

---

**Reading the columns together.** Each of the five customer problems corresponds to one of UKRN-S' five roles. Problem 1 (comparative gap) is the **Evaluator's** primary output. Problem 2 (delivery muscle) is the **Training Manager's**. Problem 3 (legitimacy gap) is the **Convener's**. Problem 4 (isolation) is the **Institutional Leads** exchange's. Problem 5 (procurement-grade evidence) is the **Researcher-Advisor's** verification harness. The five-role design — currently motivated in §3 of the working paper from the *operational* side (these are the functions the operation needs to run) — is recoverable from the *customer* side (these are the problems institutions are hiring UKRN-S to solve). The five problems are also a stage model: an institution can move through them as it travels from mismatch into multiplied, and UKRN-S' offer to that institution should track which stage it currently sits in rather than presenting the same product to all.

---

## The solutions are not always training: modality of intervention by problem

A natural way to read the five customer problems is to ask, for each, *"what training would solve this?"* — UKRN-S inherits a training brief, and the institutions in its network expect a training offer. But the right column of the prior section quietly reveals that the actual UKRN-S response to most of the problems is *not* training. Only one of the five problems — the delivery-muscle gap — is solved by training delivered to the institution. The other four are solved by interventions of a different shape: an analysis output the institution consumes, a sector-level relationship it gets cited in, a peer cohort it joins, an evidence product its finance director can use. The five-role design works because the operation runs *five different modalities of intervention in coupled sequence*, not because it delivers training competently along five dimensions.

The summary table below makes the asymmetry visible. The two columns of each per-problem table that follows are a side-by-side of (a) what the training-shaped response to that problem would be, and (b) what the actual modality of UKRN-S' response is. The right column is the same content as the prior section's right column, viewed through the lens of "what kind of intervention is this, really?"

### Modalities at a glance

| # | Customer problem | What a training-shaped reading would prescribe | Actual modality of UKRN-S' response |
|---|---|---|---|
| 1 | Comparative blind spot | Train the open-research lead in benchmarking methods | **Analysis-as-product** (the institution consumes a sector-scale comparative report) |
| 2 | Strategy-to-delivery gap | Train cohorts of staff in open-research topics | **Training delivery** (this is the one problem whose modality really is training) |
| 3 | Legitimacy gap | Train senior leaders in why open research matters | **Sector convening and translation** (the institutional layer is moved by sector signals, not by being trained) |
| 4 | Isolation problem | Train the isolated practitioner more deeply | **Cohort assembly / network membership** (the product is the peer cohort itself) |
| 5 | Procurement-grade evidence gap | Train the lead in writing business cases for open research | **Verification and indicators** (the customer consumes an evidence product, not a skill) |

Four of the five problems are solved by something other than training. That ratio is what the next five tables expand on.

### Problem 1 — Comparative blind spot

**Modality: analysis-as-product.**

| If approached as a training problem | What the customer actually needs |
|---|---|
| Send the open-research lead on a benchmarking-methods course. Possibly run an in-house workshop on "how to interpret training-throughput data." After the course, the lead is better equipped *in principle* to construct a comparative frame — but they still do not have the sector-wide data to put into it, and they still do not have peer institutions' permission to publish comparative analysis under their own institution's name. The training-shaped response gives the customer a capability they cannot then exercise. | A regular, externally-produced cross-institutional analysis report, delivered quarterly, that the customer consumes rather than constructs. The Evaluator produces it at sector scale; the institution does not. The analysis carries the kind of authority that an internally-produced benchmarking exercise cannot, because the producer's remit is the network rather than any one of its members. The customer's job changes from *building the comparative frame* to *acting on it.* |

### Problem 2 — Strategy-to-delivery gap

**Modality: training delivery.**

| If approached as a training problem | What the customer actually needs |
|---|---|
| Run cohorts of staff through open-research training — FAIR data for research-support colleagues, preregistration for early-career researchers, reproducibility methods for STEM postgraduates, qualitative methods for AHSS contexts. Track attendance, follow up with the cohort, produce a curriculum that can be re-run. This is the canonical training-shaped response, and in this case it is also the right one. | The training-shaped reading lands. The Training Manager runs sustained, network-scale delivery; the customer attaches to an operating training programme rather than building one. Topic-faceted specialism matches the offer to the customer's first cohort. The verification harness produces evidence that the delivery worked. This is the one problem where the naive reading and the actual modality coincide — and it is also the only problem in the five where UKRN-S' brand and the customer's expectation ("we are buying training") align without translation. |

### Problem 3 — Legitimacy gap

**Modality: sector convening and translation.**

| If approached as a training problem | What the customer actually needs |
|---|---|
| Run "open-research for senior leaders" briefings — a half-day workshop, perhaps an executive education product, aimed at deputy PVCs and faculty research deans. Tell them why open research matters and what they should be saying in their strategy document. This is a common ORP-era response and it does not work: senior leaders' calculus is set by what their peer institutions and sector bodies are doing, not by what a half-day briefing told them. The training-shaped response treats institutional legitimation as a knowledge gap when it is in fact a coordination gap. | UKRN-S does not train the PVC. UKRN-S changes what is happening at OSMI, at UUK, at the REF cycle level, and in the sector-facing publications the PVC's peers read — so the PVC's calculus is shifted by the surrounding conversation rather than by an attempt to address them directly. The Convener's work makes the institutional layer above the delivering team responsive to the team's existing output, by changing the sector context that institutional layer is reading. The intervention is on the *network*, not on the *individual*. |

### Problem 4 — Isolation problem

**Modality: cohort assembly / network membership.**

| If approached as a training problem | What the customer actually needs |
|---|---|
| Provide the isolated practitioner with more training, deeper training, or one-to-one mentoring on open-research practice. This is what the customer is least likely to need: the practitioner is already informed, already motivated, and already attending events. The barrier is not knowledge or skill but the absence of a local critical mass and the absence of a peer reference point. Training them more deeply produces a more knowledgeable isolated practitioner, which is exactly the wrong direction of travel. | The product is the peer cohort itself. The Institutional Leads exchange assembles a cross-institutional grouping of the *only-one-at-my-institution* roles, and the cohort's existence is the artefact the customer needs. Membership converts the line-manager conversation from "you have an obscure brief" into "you sit inside a national network of equivalents." The training content delivered to the cohort is real, but secondary — the cohort would be valuable to the customer even if the content were thin, because the value being delivered is *belonging to a sector-scale community*, not *receiving instruction*. |

### Problem 5 — Procurement-grade evidence gap

**Modality: verification and indicators.**

| If approached as a training problem | What the customer actually needs |
|---|---|
| Train the open-research lead in writing business cases. Possibly run a workshop on "making the case to your finance director" with a template attached. This is the consultancy industry's reflex response and it does not reach the problem: the customer's evidence shortage is not a writing-skill shortage. They already know how to draft a renewal paper. What they lack is *evidence in the form a procurement conversation runs on* — outcomes against sector-recognised indicators, not satisfaction scores against an internal survey. | The Researcher-Advisor's verification harness produces outcome-level evidence calibrated against sector indicators. The indicators-track-operationalisation capability surfaces that evidence in the form sector bodies already use, so the finance director's "is this an OSMI-recognised indicator?" question has a yes answer. The REF-cycle alignment work translates outputs into the procurement language the institution already uses for REF-relevant investments. The customer is not learning to write a better case; they are receiving evidence that was the right shape from the moment it was produced. |

---

**Reading the section.** What this brings out is that the five-role design's coherence comes from the *modality variety*, not from depth in any one modality. UKRN-S delivers an analysis product, runs training, convenes at sector level, assembles peer cohorts, and produces verification evidence — and the customer in any given stage needs only some of these at any given time, but the operation has to be able to produce all five because institutions sit in different stages simultaneously. A training-provider framing would deliver four-fifths of nothing to the customers it is positioned for; a five-modality operating frame is what UKRN-S inherits and is the right description of what its institutions are buying.

This is also the connection back to §3 of the working paper. §3 currently motivates the five-role design from the operational-necessity side (these are the functions an open-research training operation has to run); the customer-side argument here motivates it from the demand side (these are the five problems the network has, and each problem requires a different intervention modality). The two readings meet at the same five-role design — which is the strongest available evidence that the design is the right shape for the brief.
