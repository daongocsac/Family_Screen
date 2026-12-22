FROM node:20-alpine
WORKDIR /app

COPY cloud/package.json ./cloud/package.json
RUN cd cloud && npm install --omit=dev

COPY cloud ./cloud
COPY sender ./sender

ENV NODE_ENV=production
ENV PORT=3000
EXPOSE 3000

CMD ["node", "cloud/server.js"]
