# Build stage: compile the Angular app (no local Node needed)
# Angular 22 needs Node ^22.22.3 || ^24.15.0 || >=26
FROM node:22.22.3-alpine AS build
WORKDIR /src
COPY package.json ./
RUN npm install --no-audit --no-fund
COPY . .
RUN npx ng build --configuration production

# Runtime stage: nginx serves the UI and routes /api/* to the Spring Boot services
FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist/shopkube-ui/browser /usr/share/nginx/html
EXPOSE 80
