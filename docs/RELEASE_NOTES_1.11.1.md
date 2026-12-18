## Kontho Reader 1.11.1

- **Sorting by date is fixed.** "Date · oldest first" and "Date · newest first" now work for every book. Books found through all-files access had no readable date, so they were never ordered by date. The date is now read from the file itself.
- Books whose date can't be read are always listed last, in both directions, instead of mixing into the order. Books with the same date are put in name order.
- **Name sort now counts numbers properly**, so "Book 2" comes before "Book 10". Z–A is the exact reverse of A–Z.
- Sorting is faster on large libraries: each file's date is looked up once instead of many times.
- The Show filters (favourites, not started, in progress, finished, format and collection) were checked and work as intended.
