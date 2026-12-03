-- Part 2 C5: candidates browse jobs. Only OPEN jobs are listed to them; location is shown and filterable.
ALTER TABLE jobs ADD COLUMN status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED'));
ALTER TABLE jobs ADD COLUMN location TEXT;   -- e.g. 'Bengaluru', 'Remote'

UPDATE jobs SET location = 'Bengaluru' WHERE id = '00000000-0000-0000-0000-000000000001';
UPDATE jobs SET location = 'Pune'      WHERE id = '00000000-0000-0000-0000-000000000002';
