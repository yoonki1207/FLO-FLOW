# The web client's container image: the built files, served by nginx. From src/frontend:
#   docker build -t transcoder-frontend .
# Requests to /api never reach it: the load balancer in front sends them to the api.
FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.31-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
