# 0080: Attempt limits count per connecting client

- Status: Accepted
- Date: 2026-12-26
- Supersedes in part: 0044 and 0056 (how the attempt limiter identifies a client)

## Context

Device pairing and the admin login each allow 10 failed attempts per client in 60 seconds.
The app runs in two settings: on Railway, behind Railway's edge, and on a self-hoster's own
machine, often with no proxy. One rule has to identify the client in both, and the counts
need a bounded size and lifetime.

Railway documents `X-Real-IP` as the client's remote IP
([Specs & Limits](https://docs.railway.com/networking/public-networking/specs-and-limits)).
Its staff recommend that header for rate limits and state that the edge writes it on every
request ([answer](https://station.railway.com/questions/security-clarification-x-forwarded-for-fb0bba28)).

## Decision

- The limiter counts attempts per connecting client and forgets them after the window.
- The client is the socket address unless the deployment names a header in
  `CLIENT_IP_HEADER`. On Railway, recognised by `RAILWAY_ENVIRONMENT_NAME`, the default is
  `X-Real-IP`. No other forwarded header is read.
- If the header holds several entries, the last one counts, because the nearest proxy wrote
  it. A missing or malformed value falls back to the socket address.
- IPv6 addresses count per /64 network, the block one connection normally gets.
- At most 5,000 clients below the limit and 5,000 at the limit are held. When a group is
  full, the client whose latest failure is oldest makes room. Because the groups are separate,
  new clients are always served and do not displace a client that has reached the limit.
- There is no shared ceiling on failed admin logins. It would have to refuse a correct
  password once reached, and the operator must always be able to sign in.

## Alternatives considered

- **Last `X-Forwarded-For` entry on Railway:** Railway does not promise a fixed number of
  entries.
- **Trusting known proxy address ranges:** Railway says its proxy addresses are not stable.
- **Refusing new clients when full:** it would keep everyone else out.

## Consequences

- A self-hoster with a proxy must set `CLIENT_IP_HEADER`, or everyone behind it shares one
  count. It must name a header that the proxy writes itself.
- On Railway the header describes requests that arrive through the public HTTP edge. Review
  this decision before adding another way in.
- People behind one address share a count, as before.
- Counts live in memory: a restart clears them, and a second instance would count separately.
- The admin password should still be long and random.
