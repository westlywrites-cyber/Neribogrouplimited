Stage 1 sync memory fix (SyncEngine.kt only)
- Update pull asks for small pages (20 documents or 1.5 MB), so a big document comes alone.
- Documents already on the phone are skipped before they are turned into text, and each document's data is freed once read.
- The safety check before an upload runs only when the phone has the memory for it (about 12 times the ledger text); otherwise it is skipped.
- An out-of-memory stop now says which step it was in, and lets go of the cached copies.
