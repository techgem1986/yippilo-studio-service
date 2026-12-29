-- V017: persist OAuth refresh tokens for YouTube only. Google issues a long-lived refresh token
-- (offline access) that renews expired access tokens; Meta long-lived tokens are re-acquired by
-- reconnecting, so storing a second copy of the token adds secret surface without benefit.

UPDATE social_accounts
   SET encrypted_refresh_token = NULL
 WHERE platform <> 'YOUTUBE'
   AND encrypted_refresh_token IS NOT NULL;