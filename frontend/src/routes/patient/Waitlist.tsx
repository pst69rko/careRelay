import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink } from 'react-router';
import { Box, Button, Paper, Stack, Switch, FormControlLabel, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader, StatusChip, errorText } from '../../components/ui';
import { WEEKDAYS, dayLabel, whenIst } from '../../time/ist';

/** /waitlist (F24-F27): my waiting-list entries; pause (opt out), withdraw, see a pending offer. */
export function Waitlist() {
  const entries = useQuery({ queryKey: ['waitlist'], queryFn: () => api<WaitEntry[]>('/waitlist') });
  const patch = useAction({ invalidate: [['waitlist']] });
  const withdraw = useAction({ invalidate: [['waitlist']] });
  return (
    <>
      <PageHeader title="Waiting list"
        intro="When a time opens with your doctor, it is offered to people on the list one at a time, in the order they joined. You get a few minutes to say yes."
        actions={<Button component={RouterLink} to="/waitlist/new" variant="contained">Join a waiting list</Button>} />
      {entries.isLoading && <Loading />}
      <ErrorNote error={entries.error ?? patch.error ?? withdraw.error} />
      {entries.data?.length === 0 && <Empty title="You are not on any waiting list" />}
      <Stack sx={{ gap: 1.5 }}>
        {entries.data?.map((e) => (
          <Paper key={e.id} sx={{ p: 2.5 }}>
            <Stack direction="row" sx={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 1 }}>
              <Box>
                <Typography sx={{ fontWeight: 800 }}>
                  {e.type === 'EARLIER' ? 'Earlier time' : 'New visit'} with {e.doctorName}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  {dayLabel(e.from)} to {dayLabel(e.to)} · notice {e.noticeMinutes} min · by {e.channel === 'CALL' ? 'phone call' : 'inbox'}
                  {e.localWindows.length > 0 && ' · ' + e.localWindows.map((w) => `${WEEKDAYS[w.weekday].slice(0, 3)} ${w.from}-${w.to}`).join(', ')}
                </Typography>
                {e.originalVisit && (
                  <Typography variant="body2" color="text.secondary">
                    Current visit {e.originalVisit.referenceCode}, {whenIst(e.originalVisit.startAt)}
                  </Typography>
                )}
                <Typography variant="body2" color="text.secondary">Joined {whenIst(e.joinedAt)}</Typography>
              </Box>
              <Stack sx={{ alignItems: 'flex-end', gap: 1 }}>
                <StatusChip status={e.status} />
                {e.pendingOfferId && (
                  <Button component={RouterLink} to={`/inbox/offers/${e.pendingOfferId}`} variant="contained" color="secondary">
                    You have an offer
                  </Button>
                )}
              </Stack>
            </Stack>
            {e.status === 'ACTIVE' && (
              <Stack direction="row" sx={{ mt: 1.5, gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
                <FormControlLabel label={e.optedIn ? 'Receiving offers' : 'Paused'}
                  control={<Switch checked={e.optedIn} onChange={(_, v) => patch.mutate({ path: `/waitlist/${e.id}`,
                    method: 'PATCH', json: { optedIn: v, version: e.version } })} />} />
                <Button color="error" onClick={() => withdraw.mutate({ path: `/waitlist/${e.id}`, method: 'DELETE' })}>
                  Leave this list
                </Button>
              </Stack>
            )}
          </Paper>
        ))}
      </Stack>
      {patch.isError && <Typography color="error">{errorText(patch.error)}</Typography>}
    </>
  );
}
