# Move shopping data to another Android installation

Keep the original installation until you have checked the new one. An export
does not transfer your account connection, membership or provider keys.

1. On the original phone, open **History** and choose **Export data**. Check
   the lists, personal preferences and receipt count in the preview. Choose
   **Include receipt photos** to take photos with you. Photos never sync.
2. Save the file in a private location. The standard JSON file is readable.
   To create a protected ZIP, select **Protect with a passphrase** and use
   at least eight characters. Keep the passphrase separately. Usuals cannot
   recover it.
3. On the destination phone, open **History** and choose **Import data**.
   Select your file and supply the passphrase if asked. Inspect **Review
   restore** before accepting. Cancel if a destination looks wrong.
4. A local list merges into an existing local list with the same identity.
   A list from an account returns as a separate local copy, even when the
   original is still on the server. For example, a local **Camping** list
   can merge while account **Groceries** becomes a copy. To continue with
   the existing shared list, [connect to its account](server-connection.md)
   instead of relying on an archive to restore membership.
5. Check list names, quantities and an older shop. Open one of its receipts
   if you transferred photos. Keep the source installation and original file
   until you are satisfied.

## If the transfer stops

- The decoded shopping archive is limited to 32 MiB, even inside a ZIP.
  If the export is too large, save receipt photos separately and export
  again without them.
- For an interrupted import, choose **Retry restore**. If prompted, reconnect
  the account that started it. **Discard pending recovery** removes the staged
  backup and leaves data already imported in place. Keep your original file.
- A wrong passphrase cannot replace your current shopping data. Check the
  passphrase or create a fresh backup on the original phone.
