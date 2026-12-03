-- Part 2 C5: a job may opt in to telling candidates who were not selected why (the brief's share_feedback).
-- Off by default: a rejection then reads as a neutral "Not selected", nothing more.
ALTER TABLE jobs ADD COLUMN share_feedback BOOLEAN NOT NULL DEFAULT false;
