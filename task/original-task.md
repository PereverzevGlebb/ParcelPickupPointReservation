# Parcel Redirection Feature

A customer is leaving town tomorrow. Their parcel is already moving and the closest locker may fill up while they decide. Help them find a pickup point, secure the last slot and recover if someone else gets there first.

## Time Limit & Expectations
* Spend up to **3 hours** building and testing.
* **Tech leads** get **30 extra minutes** for a design note.
* Stop at the time limit and list unfinished work.
* Expect a **30-minute live review** with a small rule change.
* You can use your coding assistant throughout.

---

## Build a Working Feature

Use Kotlin. A local API, CLI or callable module with a runnable demo is sufficient. Load `parcels.json` into memory. Keep state for the session. No UI, database, deployment or real integrations required. These are fictional exercise rules.

### 1. Find options
* Accept a trusted caller ID and parcel ID.
* Only the owner can view or redirect a parcel. Give the same generic error for unknown and other people's parcels.
* Only `IN_TRANSIT` parcels qualify.
* Return points in the parcel's country with a free slot and a weight limit at least equal to its weight.
* Sort by `meters` ascending, then `ID` ascending. Distances are supplied.
* Return an empty list if none qualify.

### 2. Confirm
* Accept caller, parcel, point and a nonempty request key.
* Recheck eligibility at confirmation.
* On success consume one slot, mark the parcel `REDIRECTED` and return a receipt containing a stable confirmation ID, parcel and point.
* A parcel can be redirected once.
* Concurrent calls in one running instance must never overbook or double-book.
* Failed calls leave state unchanged.

### 3. Handle retries
* Scope keys to the caller.
* An identical retry of a successful request returns the original receipt even after the parcel changes status.
* Reusing that key with different inputs returns a conflict.
* Failed attempts do not reserve keys.
* Check ownership before exposing any receipt.

### 4. Help the customer recover
* If an otherwise eligible point is full, return a clear reason and the best remaining eligible option, or explicitly say none remain.
* Never switch automatically.

> **Example on fresh data:** U1 sees A then B for P1. U2 books A for P2. U1 tries A and gets B as a suggestion. U1 confirms B and retries after a simulated lost response. Both confirmations show the same receipt and B has one slot left.

---

## What to Submit

* **Code & Instructions:** Source, automated tests, prerequisites and exact commands to run tests and the example. Show how to reset state. Include a race test and explain the limit of your concurrency guarantee.
* **AI Assistant Usage:** Use an approved assistant (such as Claude Code / Codex / Antigravity / OpenCode) for a meaningful step. Also, a spec-driven approach is highly appreciated. Include two brief examples of what you asked, what it suggested, what you kept or changed and how you checked it. Show one specific risk you investigated. *No private chat history, company code, personal data or credentials.*
* **Architecture Note:** Explain one design trade-off and the first improvement you would make before production.

### Additional Requirement for Tech Leads
Submit a one-page design for:
* Three service instances.
* A partner that sometimes times out after accepting a booking.
* A second country with different eligibility rules.

Include:
* Who owns capacity, how uncertain bookings are resolved, what customers see, and how to roll out and reverse the change.
* Compare two approaches and split the first release into team tasks.
* Draft **C1–C4 diagrams**.

---

## Test Data (`parcels.json`)

```json
{
  "parcels": [
    {"id":"P1","owner":"U1","country":"PL","grams":5000,"status":"IN_TRANSIT"},
    {"id":"P2","owner":"U2","country":"PL","grams":2500,"status":"IN_TRANSIT"},
    {"id":"P3","owner":"U1","country":"PL","grams":1000,"status":"DELIVERED"}
  ],
  "points": [
    {"id":"A","country":"PL","maxGrams":5000,"slots":1,"meters":800},
    {"id":"B","country":"PL","maxGrams":8000,"slots":2,"meters":800},
    {"id":"C","country":"PL","maxGrams":4999,"slots":1,"meters":100},
    {"id":"D","country":"DE","maxGrams":9000,"slots":1,"meters":200},
    {"id":"E","country":"PL","maxGrams":9000,"slots":0,"meters":300}
  ]
}
```