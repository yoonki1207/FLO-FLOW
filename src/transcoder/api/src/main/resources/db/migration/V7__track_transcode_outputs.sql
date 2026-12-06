-- Where a finished job's master playlist is stored, as the transcode-worker reported it. NULL until
-- the job is SUCCEEDED. A job's status can now also be SUCCEEDED or FAILED; the column already
-- holds any of them.
ALTER TABLE transcode_jobs
    ADD COLUMN master_playlist_key VARCHAR(300) NULL;
