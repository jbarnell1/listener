FROM python:3.12-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg procps ca-certificates rclone && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements-web.txt .
RUN pip install --no-cache-dir -r requirements-web.txt numpy==2.2.6
RUN useradd --create-home --uid 1000 listener
COPY *.py ./
COPY static static
COPY templates templates
ENV LISTENER_DB=/data/listener.db LISTENER_DATA_DIR=/data PYTHONDONTWRITEBYTECODE=1
USER listener
CMD ["python","-m","uvicorn","app:app","--host","0.0.0.0","--port","8000","--root-path","/listener","--no-access-log"]
