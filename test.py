from concurrent.futures import ThreadPoolExecutor
from urllib.request import Request, urlopen
from urllib.error import HTTPError
import uuid, time, json

client = uuid.uuid4().hex
def hit(i, policy="token/5/90", user=client):
    port = 8080 + i%2
    try:
        reply = urlopen(Request(f"http://127.0.0.1:{port}/hit/{policy}/{user}", method="POST"),timeout=5)
    except HTTPError as err:
        reply = err
    with reply:
        data = json.load(reply)
        assert data["node"] == port
        if reply.status == 429:
            assert int(reply.headers["Retry-After"]) >= 1 and data["retryMs"] > 0
        return reply.status

with ThreadPoolExecutor(20) as pool:
    codes = list(pool.map(hit, range(40)))
    assert codes.count(200)==5 and codes.count(429)==35, codes
assert hit(1,user=client+"b")==200
assert [hit(i,"token/1/1") for i in range(2)]==[200,429]
time.sleep(1.1)
assert hit(1,"token/1/1")==200
for i in range(3):
    before = time.time()
    pair = [hit(j,"fixed/1/10",client+str(i)) for j in range(2)]
    if int(before//10)==int(time.time()//10):
        assert pair == [200,429]
        break
else:
    raise AssertionError("Retry away from window boundary")
print("PASS: 5 accepted, 35 limited across two nodes, separate users, refill and fixed window")
