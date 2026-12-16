FROM python:3.12-slim
RUN pip install --no-cache-dir websockets==15.0.1 "psycopg[binary]==3.2.10"
COPY relay.py /relay.py
USER 10001:10001
CMD ["python","-B","-u","/relay.py"]
