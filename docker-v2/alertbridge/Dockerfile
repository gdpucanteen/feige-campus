FROM node:22.14.0-alpine3.21

WORKDIR /app
COPY --chown=node:node package.json app.mjs server.mjs ./

ENV NODE_ENV=production
USER node
EXPOSE 8060
HEALTHCHECK --interval=10s --timeout=3s --retries=3 CMD node -e "fetch('http://127.0.0.1:8060/ready').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"
CMD ["node", "server.mjs"]
