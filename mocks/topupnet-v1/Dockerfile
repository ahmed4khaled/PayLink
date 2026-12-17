FROM python:3.13-slim

WORKDIR /app/topupnet-v1
COPY mock_support.py /app/
COPY topupnet-v1/server.py .
USER nobody
EXPOSE 8083
CMD ["python", "server.py"]
