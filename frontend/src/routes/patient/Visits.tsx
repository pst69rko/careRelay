import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, ButtonBase, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Offer, Visit } from '../../api/types';
import { useMe } from '../../auth/useMe';
import { nameOf } from '../../components/Layout';
import { ClockFace, Empty, ErrorNote, Hero, Loading, PageHeader, Row, Rows, Status, TextTabs, TimeLeft, display, onPine, onPineLink } from '../../components/ui';
import { dayLabel, istDate, relativeWhen, serverNow, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { myVisitWord } from '../../words';

function greeting() {
  const hour = Number(timeIst(serverNow().toISOString()).slice(0, 2));
  return hour < 12 ? 'Good morning' : hour < 17 ? 'Good afternoon' : 'Good evening';
}

function nextVisitLine(startAt: string) {
  const days = Math.round((Date.parse(istDate(startAt)) - Date.parse(todayIst())) / 86_400_000);
  return `Your next visit is ${days <= 0 ? 'today' : days === 1 ? 'tomorrow' : `in ${days} days`}`;
}

/** /visits (F19): the next visit in full, an open offer if there is one, and the rest as a quiet list. */
export function Visits() {
  const { data: me } = useMe();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const scope = params.get('scope') === 'past' ? 'past' : 'upcoming';
  const upcoming = useQuery({ queryKey: ['visits', 'upcoming'], queryFn: () => api<Visit[]>('/appointments?scope=upcoming') });
  const past = useQuery({ queryKey: ['visits', 'past'], queryFn: () => api<Visit[]>('/appointments?scope=past'), enabled: scope === 'past' });
  const offers = useQuery({ queryKey: ['offers'], queryFn: () => api<Offer[]>('/offers') });
  const offer = offers.data?.find((o) => o.status === 'PENDING' && new Date(o.expiresAt) > serverNow());
  const next = upcoming.data?.find((v) => !v.openCase);
  const current = scope === 'past' ? past : upcoming;
  const rows = scope === 'past' ? past.data : upcoming.data?.filter((v) => v !== next);
  const open = (v: Visit) => navigate(`/visits/${v.id}?${params.toString()}`);

  return (
    <>
      <PageHeader title={`${greeting()}, ${nameOf(me)}`}
        actions={next && <Button component={RouterLink} to="/find" variant="outlined">Book another visit</Button>} />
      {offer && (
        <Box component={RouterLink} to={`/inbox/offers/${offer.id}`} sx={{ display: 'flex', flexWrap: 'wrap', gap: '4px 24px', alignItems: 'center',
          color: tokens.rose, bgcolor: tokens.rose2, borderRadius: '28px', px: 3.5, py: 1.5, mb: 3, textDecoration: 'none',
          '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
          <Box component="span" sx={{ fontWeight: 600 }}>{offer.doctorName} can see you {relativeWhen(offer.startAt)}</Box>
          <Box component="span" sx={{ flex: 1 }}>Yours to take for <TimeLeft until={offer.expiresAt} /></Box>
          <Box component="span" sx={{ textDecoration: 'underline', textUnderlineOffset: 5 }}>See the offer</Box>
        </Box>
      )}
      <ErrorNote error={current.error} onRetry={() => current.refetch()} />
      {upcoming.isLoading && <Loading />}
      {upcoming.data && (
        <Hero>
          <ClockFace sx={{ width: 640, right: { xs: -470, sm: -150 }, top: -170 }} />
          <Box sx={{ position: 'relative' }}>
            {next ? (
              <>
                <Typography sx={{ color: tokens.onPine, fontSize: 18 }}>{nextVisitLine(next.startAt)}</Typography>
                <Typography component="p" sx={{ ...display, fontSize: 'clamp(72px, 12vw, 136px)', mt: 1.5, mb: 2 }}>{timeIst(next.startAt)}</Typography>
                <Typography sx={{ fontSize: 20 }}>{dayLabel(next.startAt)} with {next.doctorName}</Typography>
                <Typography sx={{ color: tokens.onPine }}>{next.specialty}, {next.durationMinutes} minutes, {next.location}</Typography>
                <Stack direction="row" sx={{ mt: 4.5, columnGap: 3.5, rowGap: 1.5, flexWrap: 'wrap' }}>
                  <Button variant="contained" sx={onPine} onClick={() => open(next)}>View visit</Button>
                  {next.status === 'BOOKED' && <>
                    <Button variant="text" sx={onPineLink} component={RouterLink} to={`/find?doctorId=${next.doctorId}&moveFrom=${next.id}`}>Move it</Button>
                    {next.earlierEntryId
                      ? <Button variant="text" sx={onPineLink} component={RouterLink} to="/waitlist">You asked for an earlier time</Button>
                      : <Button variant="text" sx={onPineLink} component={RouterLink} to={`/waitlist/new?doctorId=${next.doctorId}&originalVisitId=${next.id}`}>Ask for an earlier time</Button>}
                  </>}
                </Stack>
              </>
            ) : (
              <>
                <Typography variant="h2" sx={{ fontSize: { xs: 34, sm: 44 } }}>No visit booked</Typography>
                <Typography sx={{ color: tokens.onPine, mt: 1.5 }}>Choose a doctor and a time that suits you.</Typography>
                <Button component={RouterLink} to="/find" variant="contained" sx={[onPine, { mt: 4 }] as never}>Find a time</Button>
              </>
            )}
          </Box>
        </Hero>
      )}

      <Box component="section" sx={{ mt: { xs: 6, sm: 9 } }}>
        <TextTabs sx={{ mb: 1.5 }} value={scope} onChange={(v) => setParams(v === 'past' ? { scope: v } : {}, { replace: true })}
          options={[['upcoming', 'Coming up'], ['past', 'Past and cancelled']]} />
        {scope === 'past' && past.isLoading && <Loading />}
        {rows?.length === 0 && <Empty title={scope === 'past' ? 'No earlier visits' : 'Nothing else coming up'} />}
        {!!rows?.length && (
          <Rows>
            {rows.map((v) => (
              <Row key={v.id} sx={{ p: 0 }}>
                <ButtonBase onClick={() => open(v)} sx={{ width: '100%', display: 'flex', flexWrap: 'wrap', columnGap: 4, rowGap: 1, py: 3, textAlign: 'left',
                  justifyContent: 'flex-start', '&:hover .t': { textDecoration: 'underline', textUnderlineOffset: 5, textDecorationThickness: 1 },
                  '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
                  <Box component="span" sx={{ ...display, fontSize: 28, width: 92 }}>{timeIst(v.startAt)}</Box>
                  <Box component="span" sx={{ flex: '1 1 220px' }}>
                    <Box component="span" className="t" sx={{ display: 'block', fontSize: 18 }}>{dayLabel(v.startAt)} with {v.doctorName}</Box>
                    <Box component="span" sx={{ color: tokens.ink2 }}>{v.specialty}, {v.durationMinutes} minutes</Box>
                  </Box>
                  <Status word={v.openCase ? ['The clinic is finding you a new time', 'warn'] : myVisitWord(v.status)} wrap />
                </ButtonBase>
              </Row>
            ))}
          </Rows>
        )}
      </Box>
    </>
  );
}
