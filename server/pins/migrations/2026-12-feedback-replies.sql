-- 1.12: ответы на отзывы. npx wrangler d1 execute svetlyachok-pins --remote --file migrations/2026-12-feedback-replies.sql
ALTER TABLE feedback ADD COLUMN kind TEXT;
ALTER TABLE feedback ADD COLUMN ctx TEXT;
ALTER TABLE feedback ADD COLUMN tg_msg INTEGER;
ALTER TABLE feedback ADD COLUMN reply TEXT;
ALTER TABLE feedback ADD COLUMN replied INTEGER;
ALTER TABLE feedback ADD COLUMN parent INTEGER;
CREATE INDEX IF NOT EXISTS feedback_tg ON feedback(tg_msg);
