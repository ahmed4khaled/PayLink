FROM python:3.13-slim

WORKDIR /app/aquaco-v1
COPY mock_support.py /app/
COPY aquaco-v1/server.py .
USER nobody
EXPOSE 8082
CMD ["python", "server.py"]
