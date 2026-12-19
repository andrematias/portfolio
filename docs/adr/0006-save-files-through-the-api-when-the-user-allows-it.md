# Save files through the API when the user allows it

ADR 0002 left saving out of v1: every API write stays in memory, so the user can review it and
discard it by closing the file without saving. That kept agents harmless, but it also meant a
sync run by an agent was never finished until a person pressed Save.

**Decision**

`POST /v1/files/{file}/save` writes an open file to its path, through the same code as the user's
Save, backup before saving included. It is refused (`409 save-not-allowed`) unless the user ticks
**Allow API clients to save files** on the MCP Server & REST API preference page; the switch is off
by default and applies to every enabled file. A file without unsaved changes is not written. The
save runs on the UI thread behind the modal-dialog gate like any other write, opens no dialog, and is
recorded in the Error Log view.

**Consequences**

With the switch off nothing changes from ADR 0002. With it on, an agent's changes can become
permanent without review; the backup taken before saving is the way back.

**Rejected**

A save per request with the approval prompt of pairing: a dialog for every save would be clicked
through, and a client waiting on it would park one of the two worker threads. A per-file switch: the
file table already decides which files a client sees at all, and a second column there would ask
the user the same question twice.
