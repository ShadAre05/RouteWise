# syntax=docker/dockerfile:1.7
# RouteWise API (FastAPI). One image serves the API and the fuel-price importer (another command, same code).
# Stages:  deps -> runtime (the production image)  |  runtime -> dev (tests, debugger; never deployed)
# Build:   docker build -t routewise-backend:1.0 backend            (target runtime is the last-but-one stage = default)
ARG PYTHON_IMAGE=python:3.13-slim

# ---- 1. deps: the Python packages in a virtual environment. This layer is rebuilt only when requirements.txt changes;
#         the pip download cache lives in a BuildKit cache mount, so it never enters the image.
FROM ${PYTHON_IMAGE} AS deps
ENV PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /build
COPY requirements.txt .
RUN --mount=type=cache,target=/root/.cache/pip \
    python -m venv --without-pip /opt/venv \
    && pip --python /opt/venv/bin/python install -r requirements.txt

# ---- 2. runtime: the production image = the interpreter + the virtual environment + the application code.
#         Settings come from environment variables only; nothing secret is baked in.
FROM ${PYTHON_IMAGE} AS runtime
ENV PATH="/opt/venv/bin:${PATH}" PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /srv
# the application never runs as root
RUN useradd --system --uid 10001 --no-create-home appuser
COPY --from=deps /opt/venv /opt/venv
# the code changes most often, so it is the last layer
COPY app ./app
USER appuser

EXPOSE 8000
# uvicorn is PID 1 (exec form) and shuts down gracefully on SIGTERM (docker stop)
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=15s --timeout=3s --retries=5 \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/health').status == 200 else 1)"
CMD ["uvicorn", "app.main:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000", "--proxy-headers"]

# ---- 3. dev: the runtime image plus the test tools and a debugger. Used by docker-compose.dev.yml and
#         docker-compose.test.yml (the code and the tests are mounted from the host, see those files).
FROM runtime AS dev
USER root
COPY requirements.txt requirements-dev.txt ./
RUN --mount=type=cache,target=/root/.cache/pip \
    pip --python /opt/venv/bin/python install -r requirements-dev.txt debugpy==1.8.17
USER appuser
EXPOSE 5678

# keep the production image as the default target of a plain `docker build`
FROM runtime AS default
