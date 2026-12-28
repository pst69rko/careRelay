import { useState } from 'react';
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, FormControlLabel, Stack, Switch, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { say } from '../../components/toast';
import { ConfirmPopup, Empty, ErrorNote, Loading, PageHeader, Row, Rows, Status } from '../../components/ui';
import { WEEKDAYS, dayLabel, shortDay } from '../../time/ist';
import { humanize } from '../../words';
import { Board } from '../admin/Board';
import { WaitlistForm, noticeLabel } from './WaitlistForm';

/** /waitlist (F24-F27): my waiting-list entries. Pause, change or leave one, or answer a pending offer. */
export function Waitlist() {
  const entries = useQuery({ queryKey: ['waitlist'], queryFn: () => api<WaitEntry[]>('/waitlist') });
  const patch = useAction({ invalidate: [['waitlist']] });
  const leave = useAction({ invalidate: [['waitlist'], ['visits']], onSuccess: () => { setLeaving(null); say('You left the list.'); } });
  const [editing, setEditing] = useState<WaitEntry | null>(null);
  const [leaving, setLeaving] = useState<WaitEntry | null>(null);

  return (
    <>
      <PageHeader title="Waiting list" intro="When a time opens with your doctor, it is offered to one person at a time, in the order they joined."
        actions={<Button component={RouterLink} to="/waitlist/new" variant="contained">Join a list</Button>} />
      {entries.isLoading && <Loading />}
      <ErrorNote error={entries.error ?? patch.error ?? leave.error} />
      {entries.data?.length === 0 && <Empty title="You are not on any waiting list">Join one when your doctor has no time that suits you.</Empty>}
      {!!entries.data?.length && (
        <Rows>
          {entries.data.map((e) => (
            <Row key={e.id} sx={{ py: 4.5, alignItems: 'flex-start' }}>
              <Box sx={{ flex: '1 1 380px' }}>
                <Typography variant="h2">
                  {e.originalVisit ? `Earlier than ${shortDay(e.originalVisit.startAt)} with ${e.doctorName}` : `A new visit with ${e.doctorName}`}
                </Typography>
                <Typography sx={{ mt: 1 }}>{dayLabel(e.from)} to {dayLabel(e.to)}{e.localWindows.length === 0 && ', any time of day'}</Typography>
                {e.localWindows.length > 0 && (
                  <Typography>{e.localWindows.map((w) => `${WEEKDAYS[w.weekday]} ${w.from.slice(0, 5)} to ${w.to.slice(0, 5)}`).join(', ')}</Typography>
                )}
                <Typography color="textSecondary">By {e.channel === 'CALL' ? 'phone' : 'inbox'}, at least {noticeLabel(e.noticeMinutes)}</Typography>
                {e.pendingOfferId && (
                  <Button component={RouterLink} to={`/inbox/offers/${e.pendingOfferId}`} variant="contained" color="secondary" size="small" sx={{ mt: 2.5 }}>
                    You have an offer
                  </Button>
                )}
              </Box>
              {e.status === 'ACTIVE' ? (
                <Stack sx={{ alignItems: 'flex-start' }}>
                  <FormControlLabel label={e.optedIn ? 'Receiving offers' : 'Paused'} sx={{ m: 0, minHeight: 44 }}
                    control={<Switch checked={e.optedIn} disabled={patch.isPending} onChange={(_, v) => patch.mutate({ path: `/waitlist/${e.id}`,
                      method: 'PATCH', json: { optedIn: v, version: e.version } })} />} />
                  <Stack direction="row" sx={{ gap: 3 }}>
                    <Button variant="text" onClick={() => setEditing(e)}>Change</Button>
                    <Button variant="text" color="error" onClick={() => setLeaving(e)}>Leave this list</Button>
                  </Stack>
                </Stack>
              ) : <Status word={[humanize(e.status), 'quiet']} />}
            </Row>
          ))}
        </Rows>
      )}
      {editing && <WaitlistForm entry={editing} onClose={() => setEditing(null)} />}
      {leaving && (
        <ConfirmPopup title="Leave this list?" confirmLabel="Leave the list" keepLabel="Stay on it" busy={leave.isPending} onClose={() => setLeaving(null)}
          onConfirm={() => leave.mutate({ path: `/waitlist/${leaving.id}`, method: 'DELETE' })}>
          <Typography color="textSecondary">You lose your place with {leaving.doctorName}. Your booked visits do not change.</Typography>
        </ConfirmPopup>
      )}
    </>
  );
}

/** /waitlist/new (F24): the form opens at the side of the list, or of the front desk for reception. */
export function WaitlistNew() {
  const { data: me } = useMe();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const staff = me?.role === 'ADMIN';
  return (
    <>
      {staff ? <Board /> : <Waitlist />}
      <WaitlistForm staff={staff} doctorId={params.get('doctorId') ?? ''} originalVisitId={params.get('originalVisitId') ?? ''}
        patientId={params.get('patientId') ?? ''} onClose={() => navigate(staff ? '/admin/board' : '/waitlist')} />
    </>
  );
}
