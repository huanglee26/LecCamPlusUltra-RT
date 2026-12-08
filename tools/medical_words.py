#!/usr/bin/env python3
"""
The built-in words that transcripts expect (the "Subject" choice), grouped by field.

Edit the lists here, then run:   python3 tools/medical_words.py
It writes them into windows/app.html (between the MEDICAL-WORDS markers) and
LecCamPlusUltra/.../MedicalWords.java, so the PC and phone apps stay the same.
"python3 tools/medical_words.py --check" only checks that both are up to date.

Each list is in order of importance: Whisper's prompt holds about 40 terms,
after the words typed, read off the slides and saved as corrections.
Pick terms that are easy to mishear or misspell (drug and organism names, names of
people and laws, eponyms, Latin, abbreviations), not everyday words. Every subject
must be in one of the GROUPS.
"""
import json, re, sys, pathlib

SUBJECTS = [
    ("med", "Medicine (general)", """
pathophysiology, etiology, differential diagnosis, prognosis, comorbidities, sequelae, idiopathic, iatrogenic,
nosocomial, prophylaxis, contraindication, hypertension, diabetes mellitus, dyslipidemia, myocardial infarction,
pneumonia, tuberculosis, sepsis, dengue, leptospirosis, hemoglobin, creatinine, electrolytes, CBC, ECG, chest X-ray,
CT scan, MRI, auscultation, palpation, tachycardia, bradycardia, dyspnea, edema, jaundice, cyanosis, anemia,
thrombocytopenia, paracetamol, amoxicillin, ceftriaxone, metformin, amlodipine, losartan, salbutamol, omeprazole"""),
    ("anat", "Anatomy", """
anterior, posterior, proximal, distal, medial, lateral, sagittal, coronal, ipsilateral, contralateral, brachial plexus,
sternocleidomastoid, trapezius, latissimus dorsi, deltoid, biceps brachii, gluteus maximus, quadriceps femoris,
gastrocnemius, scapula, clavicle, humerus, ulna, femur, tibia, fibula, vertebrae, sacrum, coccyx, cranial nerves,
trigeminal nerve, vagus nerve, phrenic nerve, sciatic nerve, femoral artery, aorta, vena cava, pericardium, pleura,
peritoneum, mediastinum, diaphragm, duodenum, jejunum, ileum, cecum, sigmoid colon, retroperitoneal, inguinal canal"""),
    ("phys", "Physiology", """
homeostasis, action potential, depolarization, repolarization, hyperpolarization, resting membrane potential,
sodium-potassium pump, neurotransmitter, acetylcholine, norepinephrine, epinephrine, dopamine, serotonin, cardiac output,
stroke volume, preload, afterload, Frank-Starling, baroreceptor, renin-angiotensin-aldosterone system,
glomerular filtration rate, loop of Henle, antidiuretic hormone, aldosterone, surfactant, compliance, tidal volume,
ventilation-perfusion, oxyhemoglobin dissociation curve, partial pressure, hypothalamus, pituitary, cortisol, thyroxine,
insulin, glucagon, osmolality, oncotic pressure, hydrostatic pressure, sarcomere, actin, myosin, troponin, peristalsis"""),
    ("bioc", "Biochemistry", """
glycolysis, gluconeogenesis, glycogenolysis, glycogenesis, Krebs cycle, electron transport chain,
oxidative phosphorylation, ATP, NADH, FADH2, acetyl-CoA, pyruvate, lactate, beta-oxidation, ketogenesis, ketone bodies,
lipogenesis, cholesterol, triglycerides, lipoproteins, LDL, HDL, urea cycle, transamination, amino acids,
Michaelis-Menten, Km, Vmax, coenzyme, cofactor, thiamine, riboflavin, niacin, pyridoxine, cobalamin, folate,
DNA replication, transcription, translation, mRNA, purine, pyrimidine, phenylketonuria, G6PD deficiency,
glycogen storage disease"""),
    ("pharm", "Pharmacology", """
pharmacokinetics, pharmacodynamics, bioavailability, half-life, clearance, volume of distribution, first-pass metabolism,
cytochrome P450, agonist, antagonist, therapeutic index, loading dose, adverse drug reaction, beta blockers,
ACE inhibitors, angiotensin receptor blockers, calcium channel blockers, furosemide, hydrochlorothiazide, spironolactone,
digoxin, warfarin, heparin, enoxaparin, clopidogrel, aspirin, atorvastatin, NSAIDs, ibuprofen, celecoxib, morphine,
tramadol, naloxone, prednisone, dexamethasone, hydrocortisone, gentamicin, vancomycin, piperacillin-tazobactam,
meropenem, azithromycin, ciprofloxacin, metronidazole, cotrimoxazole, isoniazid, rifampicin, pyrazinamide, ethambutol,
propofol, ketamine, midazolam, lidocaine"""),
    ("micro", "Microbiology & parasitology", """
Staphylococcus aureus, MRSA, Streptococcus pyogenes, Streptococcus pneumoniae, Enterococcus, Escherichia coli,
Klebsiella pneumoniae, Pseudomonas aeruginosa, Salmonella Typhi, Shigella, Vibrio cholerae, Neisseria gonorrhoeae,
Neisseria meningitidis, Haemophilus influenzae, Mycobacterium tuberculosis, Mycobacterium leprae, Clostridioides difficile,
Clostridium tetani, Leptospira, Treponema pallidum, Chlamydia trachomatis, Helicobacter pylori, Gram-positive,
Gram-negative, acid-fast bacilli, Ziehl-Neelsen, Candida albicans, Aspergillus, Cryptococcus, hepatitis B, HIV,
influenza, rabies, Plasmodium falciparum, Plasmodium vivax, Entamoeba histolytica, Giardia lamblia,
Ascaris lumbricoides, Trichuris trichiura, hookworm, Schistosoma japonicum, Taenia solium, Enterobius vermicularis,
Capillaria philippinensis"""),
    ("path", "Pathology", """
neoplasia, metaplasia, dysplasia, hyperplasia, hypertrophy, atrophy, apoptosis, necrosis, coagulative necrosis,
liquefactive necrosis, caseous necrosis, fibrinoid necrosis, granuloma, exudate, transudate, thrombosis, embolism,
infarction, ischemia, hemorrhage, amyloidosis, carcinoma, adenocarcinoma, squamous cell carcinoma, sarcoma, lymphoma,
leukemia, metastasis, oncogene, tumor suppressor gene, p53, histopathology, biopsy, cytology, hematoxylin and eosin,
immunohistochemistry, atherosclerosis, cirrhosis, glomerulonephritis, nephrotic syndrome, hepatocellular carcinoma"""),
    ("im", "Internal medicine", """
hypertension, heart failure, atrial fibrillation, acute coronary syndrome, STEMI, NSTEMI, troponin, COPD, asthma,
community-acquired pneumonia, pulmonary tuberculosis, chronic kidney disease, acute kidney injury, hemodialysis,
diabetic ketoacidosis, hyperosmolar hyperglycemic state, HbA1c, thyrotoxicosis, hypothyroidism, Cushing syndrome,
Addison disease, cirrhosis, hepatic encephalopathy, upper GI bleeding, peptic ulcer disease, pancreatitis,
systemic lupus erythematosus, rheumatoid arthritis, gout, stroke, transient ischemic attack, Glasgow Coma Scale,
septic shock, dengue hemorrhagic fever, leptospirosis, hyponatremia, hyperkalemia, arterial blood gas,
metabolic acidosis, thrombocytopenia, echocardiogram"""),
    ("surg", "Surgery & anesthesia", """
appendicitis, cholecystitis, cholelithiasis, choledocholithiasis, laparotomy, laparoscopy, cholecystectomy, appendectomy,
herniorrhaphy, inguinal hernia, bowel obstruction, peritonitis, debridement, anastomosis, incision and drainage,
hemostasis, electrocautery, ATLS, primary survey, hypovolemic shock, tension pneumothorax, hemothorax,
chest tube thoracostomy, fluid resuscitation, Parkland formula, open reduction internal fixation, general anesthesia,
spinal anesthesia, epidural, propofol, ketamine, sevoflurane, isoflurane, rocuronium, succinylcholine, neostigmine,
atropine, midazolam, fentanyl, intubation, laryngoscope, endotracheal tube, ASA classification, Mallampati"""),
    ("peds", "Pediatrics", """
neonate, APGAR score, Ballard score, gestational age, preterm, small for gestational age, neonatal jaundice,
hyperbilirubinemia, phototherapy, kernicterus, colostrum, developmental milestones, growth chart, stunting, wasting,
severe acute malnutrition, kwashiorkor, marasmus, Expanded Program on Immunization, BCG, pentavalent vaccine, measles,
mumps, rubella, varicella, pertussis, diphtheria, Kawasaki disease, bronchiolitis, croup, febrile seizure,
oral rehydration solution, IMCI, intussusception, pyloric stenosis, tetralogy of Fallot, ventricular septal defect,
patent ductus arteriosus, rheumatic heart disease, acute glomerulonephritis, nephrotic syndrome, dengue"""),
    ("obgyn", "Obstetrics & gynecology", """
gravida, para, last menstrual period, age of gestation, Naegele's rule, Leopold's maneuvers, fundic height,
fetal heart tone, cephalic, breech, preeclampsia, eclampsia, magnesium sulfate, gestational diabetes, placenta previa,
abruptio placentae, ectopic pregnancy, hydatidiform mole, threatened abortion, cervical dilatation, effacement,
partograph, oxytocin, episiotomy, cesarean section, postpartum hemorrhage, uterine atony, lochia, puerperium,
amniotic fluid, oligohydramnios, polyhydramnios, cardiotocography, menarche, menopause, dysmenorrhea, amenorrhea,
polycystic ovary syndrome, endometriosis, myoma, Pap smear, cervical cancer, HPV vaccine, contraception"""),
    ("nurs", "Nursing", """
nursing care plan, nursing diagnosis, ADPIE, SOAPIE, NANDA, vital signs, oxygen saturation, intake and output,
intravenous fluids, drip rate, macrodrip, microdrip, nasogastric tube, Foley catheter, urinary catheterization,
wound care, aseptic technique, sterile technique, hand hygiene, standard precautions, isolation precautions,
pressure ulcer, Braden scale, Morse Fall Scale, ambulation, range of motion, medication administration, ten rights,
intramuscular, subcutaneous, intradermal, NPO, health teaching, discharge planning, Kardex, endorsement,
therapeutic communication"""),
    ("medtech", "Medical technology (laboratory)", """
complete blood count, hematocrit, hemoglobin, white blood cell count, differential count, platelet count,
erythrocyte sedimentation rate, peripheral blood smear, reticulocyte count, prothrombin time,
activated partial thromboplastin time, INR, blood typing, crossmatching, Coombs test, urinalysis, fecalysis,
specific gravity, fasting blood sugar, lipid profile, creatinine, blood urea nitrogen, SGPT, SGOT, alkaline phosphatase,
bilirubin, ELISA, PCR, Gram stain, acid-fast stain, culture and sensitivity, MacConkey agar, blood agar, chocolate agar,
centrifuge, spectrophotometer, venipuncture, tourniquet, EDTA tube, anticoagulant, quality control,
Levey-Jennings chart, histotechnique, microtome"""),
    ("pubh", "Public health & research", """
epidemiology, incidence, prevalence, morbidity, mortality, case fatality rate, attack rate, surveillance, outbreak,
endemic, epidemic, pandemic, primary health care, Department of Health, PhilHealth, barangay health station,
rural health unit, barangay health worker, Universal Health Care, TB-DOTS, Expanded Program on Immunization,
family planning, maternal mortality ratio, infant mortality rate, herd immunity, vector control, sanitation,
health promotion, cross-sectional study, cohort study, case-control study, randomized controlled trial, odds ratio,
relative risk, confidence interval, p-value, sensitivity, specificity, positive predictive value, Health Belief Model"""),
    ("bio", "Biology", """
photosynthesis, chloroplast, mitochondria, ribosome, endoplasmic reticulum, Golgi apparatus, lysosome, cytoplasm,
prokaryote, eukaryote, mitosis, meiosis, chromosome, chromatid, centromere, DNA replication, transcription, translation,
messenger RNA, codon, allele, genotype, phenotype, homozygous, heterozygous, Mendelian inheritance, Punnett square,
natural selection, phylogeny, taxonomy, binomial nomenclature, angiosperm, gymnosperm, xylem, phloem, stomata,
transpiration, ecosystem, biodiversity, symbiosis, trophic level, osmosis, diffusion, enzyme, substrate"""),
    ("chem", "Chemistry", """
stoichiometry, molarity, molality, mole concept, Avogadro's number, electronegativity, ionization energy,
electron configuration, valence electrons, covalent bond, ionic bond, hydrogen bond, Van der Waals forces,
Lewis structure, VSEPR, hybridization, enthalpy, entropy, Gibbs free energy, exothermic, endothermic,
equilibrium constant, Le Chatelier's principle, reaction rate, catalyst, activation energy, oxidation, reduction, redox,
titration, buffer solution, Brønsted-Lowry, isotope, periodic table, alkane, alkene, alkyne, benzene, functional group,
ester, isomer, chirality, polymer, precipitate, ideal gas law"""),
    ("physics", "Physics", """
Newton's laws, inertia, velocity, acceleration, displacement, momentum, impulse, kinetic energy, potential energy,
work-energy theorem, torque, angular momentum, centripetal force, coefficient of friction, free-body diagram,
projectile motion, simple harmonic motion, wavelength, frequency, amplitude, Doppler effect, refraction, diffraction,
interference, Snell's law, thermodynamics, specific heat, latent heat, Coulomb's law, electric field, Ohm's law,
capacitance, inductance, Faraday's law, Lenz's law, magnetic flux, Kirchhoff's laws, photoelectric effect,
Planck's constant, special relativity, quantum mechanics, joule, pascal"""),
    ("math", "Math & statistics", """
derivative, integral, limit, differential equation, polynomial, quadratic formula, logarithm, exponential function,
trigonometry, sine, cosine, tangent, Pythagorean theorem, matrix, determinant, eigenvalue, vector, linear algebra,
arithmetic sequence, geometric series, permutation, combination, probability, binomial distribution,
normal distribution, standard deviation, variance, mean, median, mode, z-score, t-test, chi-square, ANOVA,
regression, Pearson correlation coefficient, hypothesis testing, null hypothesis, level of significance,
Slovin's formula, Likert scale, random sampling"""),
    ("it", "Computer science & IT", """
algorithm, data structure, array, linked list, binary tree, hash table, recursion, Big O notation,
object-oriented programming, inheritance, polymorphism, encapsulation, abstraction, compiler, interpreter,
source code, debugging, syntax error, boolean, integer, string, database, SQL, primary key, foreign key, normalization,
API, HTTP, IP address, subnet mask, router, TCP/IP, DNS, firewall, encryption, cybersecurity, operating system,
cloud computing, machine learning, neural network, Python, Java, JavaScript, HTML, CSS, GitHub, Agile, Scrum"""),
    ("civil", "Civil engineering", """
structural analysis, statics, dynamics, mechanics of materials, stress, strain, modulus of elasticity, shear force,
bending moment, moment of inertia, deflection, beam, column, truss, footing, reinforced concrete, rebar,
compressive strength, slump test, aggregate, Portland cement, dead load, live load, seismic load,
National Structural Code of the Philippines, hydraulics, fluid mechanics, Bernoulli's equation, surveying, traverse,
benchmark, geotechnical engineering, soil mechanics, bearing capacity, Atterberg limits, highway engineering, pavement,
asphalt, construction management, bill of quantities, AutoCAD"""),
    ("ee", "Electrical & electronics", """
voltage, current, resistance, Ohm's law, Kirchhoff's voltage law, Thevenin's theorem, Norton's theorem, impedance,
reactance, capacitor, inductor, transformer, alternating current, direct current, phasor, power factor, three-phase,
diode, rectifier, transistor, MOSFET, operational amplifier, oscillator, logic gate, flip-flop, microcontroller,
Arduino, printed circuit board, multimeter, oscilloscope, frequency response, Fourier transform, Laplace transform,
signal processing, modulation, generator, induction motor, circuit breaker, grounding, Philippine Electrical Code,
kilowatt-hour"""),
    ("mech", "Mechanical engineering", """
thermodynamics, first law of thermodynamics, entropy, enthalpy, Carnot cycle, Rankine cycle, Otto cycle, Brayton cycle,
heat transfer, conduction, convection, radiation, heat exchanger, fluid mechanics, Reynolds number, laminar flow,
turbulent flow, viscosity, pump, compressor, turbine, refrigeration cycle, coefficient of performance,
psychrometric chart, machine design, gear ratio, bearing, shaft, torque, fatigue, factor of safety, tolerance,
kinematics, vibration, CNC machining, welding, metallurgy, tensile strength, hardness, SolidWorks,
internal combustion engine"""),
    ("acct", "Accounting", """
assets, liabilities, owner's equity, accounting equation, debit, credit, journal entry, general ledger, trial balance,
adjusting entries, closing entries, accrual basis, accounts receivable, accounts payable, depreciation,
straight-line method, amortization, inventory, FIFO, weighted average, cost of goods sold, income statement,
balance sheet, statement of cash flows, statement of changes in equity, retained earnings, IFRS, PFRS, GAAP, audit,
auditor's report, internal control, BIR, VAT, withholding tax, income tax, cost accounting, standard costing,
variance analysis, break-even point, contribution margin, financial ratios, CPA board exam"""),
    ("econ", "Economics", """
supply and demand, equilibrium price, elasticity, price elasticity of demand, marginal utility, opportunity cost,
scarcity, comparative advantage, absolute advantage, production possibilities frontier, law of diminishing returns,
economies of scale, perfect competition, monopoly, oligopoly, monopolistic competition, externality, public goods,
GDP, GNP, GNI, inflation, deflation, consumer price index, unemployment rate, fiscal policy, monetary policy,
Bangko Sentral ng Pilipinas, interest rate, money supply, aggregate demand, aggregate supply, Phillips curve,
Keynesian, multiplier effect, balance of payments, exchange rate, tariff, remittances, Gini coefficient, Lorenz curve"""),
    ("bus", "Business & marketing", """
SWOT analysis, PESTLE analysis, Porter's five forces, value proposition, target market, market segmentation,
positioning, marketing mix, 4Ps, product life cycle, brand equity, consumer behavior,
customer relationship management, supply chain, logistics, inventory management, just-in-time,
total quality management, Six Sigma, Kaizen, organizational structure, human resource management, recruitment,
performance appraisal, Maslow's hierarchy of needs, stakeholder, corporate social responsibility, business plan,
feasibility study, return on investment, net present value, cash flow, working capital, entrepreneurship, startup,
e-commerce, digital marketing, search engine optimization, KPI, Securities and Exchange Commission, DTI"""),
    ("psych", "Psychology", """
cognition, perception, sensation, classical conditioning, operant conditioning, reinforcement, Pavlov, Skinner, Freud,
id, ego, superego, defense mechanisms, Erikson's psychosocial stages, Piaget's cognitive development, Kohlberg,
attachment theory, Bowlby, cognitive dissonance, conformity, obedience, Milgram, Zimbardo, social learning theory,
Bandura, Big Five personality traits, intelligence quotient, psychometrics, reliability, validity, DSM-5,
schizophrenia, bipolar disorder, major depressive disorder, generalized anxiety disorder,
cognitive behavioral therapy, limbic system, amygdala, hippocampus, Sikolohiyang Pilipino, kapwa"""),
    ("law", "Law", """
Philippine Constitution, Bill of Rights, due process, equal protection, Civil Code, Revised Penal Code, Family Code,
Rules of Court, Labor Code, jurisprudence, stare decisis, Supreme Court, ratio decidendi, obiter dictum, plaintiff,
defendant, petitioner, respondent, accused, complainant, felony, mitigating circumstances, aggravating circumstances,
reclusion perpetua, estafa, habeas corpus, certiorari, mandamus, injunction, obligations and contracts, prescription,
damages, quasi-delict, ownership, possession, easement, succession, legitime, intestate, testate, holographic will,
annulment, bar exam"""),
    ("polsci", "Political science", """
sovereignty, separation of powers, checks and balances, executive branch, legislative branch, judicial branch,
bicameral, Senate, House of Representatives, party-list, Commission on Elections, Commission on Audit,
Civil Service Commission, Ombudsman, local government unit, Local Government Code, barangay, municipality,
decentralization, federalism, unitary, parliamentary, presidential system, democracy, authoritarianism, ideology,
liberalism, conservatism, socialism, nationalism, political dynasty, suffrage, referendum, plebiscite, impeachment,
foreign policy, ASEAN, United Nations, international relations, realism"""),
    ("educ", "Education", """
pedagogy, andragogy, curriculum, K to 12, DepEd, CHED, TESDA, learning competencies, lesson plan, daily lesson log,
learning objectives, Bloom's taxonomy, constructivism, behaviorism, Vygotsky, zone of proximal development,
scaffolding, differentiated instruction, inclusive education, formative assessment, summative assessment, rubric,
table of specifications, item analysis, outcomes-based education, experiential learning, multiple intelligences,
classroom management, learner-centered, 21st century skills, ICT integration,
Licensure Examination for Teachers, practice teaching, field study,
Mother Tongue-Based Multilingual Education, special education, Dale's cone of experience"""),
    ("hist", "History", """
Neolithic, Spanish colonization, Magellan, Lapu-Lapu, Legazpi, encomienda, galleon trade, polo y servicio, friars,
Propaganda Movement, La Solidaridad, José Rizal, Noli Me Tangere, El Filibusterismo, Katipunan, Andrés Bonifacio,
Emilio Aguinaldo, Cry of Pugad Lawin, Malolos Congress, Philippine-American War, Treaty of Paris, Commonwealth,
Manuel L. Quezon, Japanese occupation, Bataan Death March, martial law, EDSA People Power, primary source,
secondary source, historiography, Renaissance, Reformation, French Revolution, Industrial Revolution, World War I,
World War II, Cold War, imperialism, colonialism"""),
    ("lit", "Literature", """
protagonist, antagonist, exposition, rising action, climax, falling action, denouement, foreshadowing, flashback,
point of view, stream of consciousness, symbolism, allegory, metaphor, simile, personification, hyperbole, irony,
alliteration, onomatopoeia, imagery, sonnet, iambic pentameter, free verse, stanza, epic, tragedy, satire,
Shakespeare, Homer, Florante at Laura, Francisco Balagtas, Ibong Adarna, korido, awit, Nick Joaquin,
F. Sionil José, literary criticism, formalism, Marxist criticism, feminist criticism, postcolonialism"""),
    ("philo", "Philosophy", """
epistemology, metaphysics, ontology, ethics, logic, aesthetics, Socrates, Plato, Aristotle, Socratic method,
allegory of the cave, virtue ethics, eudaimonia, Thomas Aquinas, natural law, Descartes, cogito ergo sum, empiricism,
rationalism, Locke, Hume, Kant, categorical imperative, deontology, utilitarianism, Bentham, John Stuart Mill,
existentialism, Sartre, Kierkegaard, Nietzsche, phenomenology, Heidegger, Marx, dialectic, syllogism, fallacy,
ad hominem, premise, deductive reasoning, inductive reasoning, Filipino philosophy, loob"""),
]

# The headings the Subject list is grouped under, in order, with their subjects' ids.
GROUPS = [
    ("Medicine & health", ["med", "anat", "phys", "bioc", "pharm", "micro", "path", "im", "surg", "peds", "obgyn", "nurs",
                           "medtech", "pubh"]),
    ("Sciences & math", ["bio", "chem", "physics", "math"]),
    ("Engineering & IT", ["it", "civil", "ee", "mech"]),
    ("Business", ["acct", "econ", "bus"]),
    ("Social sciences & law", ["psych", "law", "polsci"]),
    ("Education & humanities", ["educ", "hist", "lit", "philo"]),
]

ROOT = pathlib.Path(__file__).resolve().parent.parent
HTML = ROOT / "windows/app.html"
JAVA = ROOT / "LecCamPlusUltra/app/src/main/java/com/lecturerecorder/app/MedicalWords.java"
BEGIN, END = "/* MEDICAL-WORDS:BEGIN (made by tools/medical_words.py; edit the lists there) */", "/* MEDICAL-WORDS:END */"


def lists():
    group = {sid: g for g, ids in GROUPS for sid in ids}
    ids = [sid for sid, _, _ in SUBJECTS]
    assert sorted(group) == sorted(ids) and len(ids) == len(set(ids)), "every subject in exactly one group"
    order = [sid for _, gids in GROUPS for sid in gids]
    out = []
    for sid, name, text in sorted(SUBJECTS, key=lambda x: order.index(x[0])):
        words = [re.sub(r"\s+", " ", w).strip() for w in text.split(",")]
        words = [w for w in words if w]
        low = [w.lower() for w in words]
        dup = {w for w in low if low.count(w) > 1}
        assert not dup, f"{sid}: listed twice: {dup}"
        assert all('"' not in w and "\\" not in w and "|" not in w for w in words), sid
        out.append((sid, name, words, group[sid]))
    return out


def js(ls):
    rows = ",\n".join("  {id:%s,group:%s,name:%s,words:%s}" % (json.dumps(s), json.dumps(g), json.dumps(n), json.dumps(w, ensure_ascii=False)) for s, n, w, g in ls)
    return f"{BEGIN}\nconst SUBJECTS=[\n{rows}\n];\n{END}"


def java(ls):
    rows = ",\n".join('            {"%s", "%s", "%s", "%s"}' % (s, n, "|".join(w), g) for s, n, w, g in ls)
    return f"""package com.lecturerecorder.app;

// Made by tools/medical_words.py: edit the lists there, then run it again.

/** The built-in words that transcripts expect, by subject: {{id, name, "word|word|...", group heading}}. */
final class MedicalWords {{
    private MedicalWords() {{}}

    static final String[][] SUBJECTS = {{
{rows}
    }};
}}
"""


def main():
    ls = lists()
    h = HTML.read_text(encoding="utf-8")
    i, j = h.index(BEGIN), h.index(END) + len(END)
    new_h = h[:i] + js(ls) + h[j:]
    new_j = java(ls)
    if "--check" in sys.argv:
        ok = new_h == h and JAVA.exists() and JAVA.read_text(encoding="utf-8") == new_j
        print("medical words up to date" if ok else "medical words are out of date: run python3 tools/medical_words.py")
        sys.exit(0 if ok else 1)
    HTML.write_text(new_h, encoding="utf-8")
    JAVA.write_text(new_j, encoding="utf-8")
    print(f"{len(ls)} subjects, {sum(len(w) for _, _, w, _ in ls)} terms written")


if __name__ == "__main__":
    main()
