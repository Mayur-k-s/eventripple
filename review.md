**Question:** how did u connect local sample apps to the live link updates?

Here is a clean 20-second version you can say in your review:

> "The five sample apps run locally on my laptop, while the main EventRipple dashboard is hosted on Vercel and the backend is on Render. Each sample app saves its action in a local outbox table and sends the event over HTTPS to our Render backend using a JWT service token signed with the same secret as Render. No ngrok or port forwarding is needed because it's a normal outbound API call. Once Render accepts and processes the event, it pushes the update in real time over SSE to the Vercel dashboard."

**If they ask "what if Render is asleep or the internet drops?":**
> "The event stays safely queued locally as `Waiting to send` and retries automatically until Render wakes up. Because every event has a unique ID, retries never create duplicates on the dashboard."

**Command (links all 5 local sample apps to Render using the cloud `JWT_SECRET`):**

```zsh
cd /Users/mayur/eventripple
set -a && source .env && set +a
read -r -s "JWT_SECRET?Render JWT_SECRET: " && echo && export JWT_SECRET
export JWT_TTL_SECONDS=604800
export BILLING_AGGREGATOR_URL="https://eventripple-backend.onrender.com"
export CRM_AGGREGATOR_URL="https://eventripple-backend.onrender.com"
export SUPPORT_AGGREGATOR_URL="https://eventripple-backend.onrender.com"
export MAIL_AGGREGATOR_URL="https://eventripple-backend.onrender.com"
export HR_AGGREGATOR_URL="https://eventripple-backend.onrender.com"
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
export CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"
export SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"
export MAIL_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs mail)"
export HR_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs hr)"
DB_PORT=3310 RABBITMQ_PORT=5674 RABBITMQ_MANAGEMENT_PORT=15674 \
NGINX_PORT=8088 BILLING_PORT=8091 CRM_PORT=8092 SUPPORT_PORT=8093 MAIL_PORT=8094 HR_PORT=8095 \
CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088 \
docker compose -p eventripple-demo --env-file .env --profile full up -d --no-deps --wait billing-app crm-app support-app mail-app hr-app
```
