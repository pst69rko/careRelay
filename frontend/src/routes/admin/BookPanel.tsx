import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Stack, TextField, Typography } from '@mui/material';
import { ApiError } from '../../api/client';
import type { Booked, PatientSummary } from '../../api/types';
import { useAction } from '../../api/useAction';
import { PatientPicker, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { LengthPick, SidePanel, errorText } from '../../components/ui';
import { addMinutes, timeIst, whenIst } from '../../time/ist';
import { AFTER_VISIT } from './AppointmentPanel';

/** The hospital administrator books a chosen time: who is coming, and why. The patient hears about it on WhatsApp. */
export function BookPanel({ slotId, startAt, minutes, lengths = [], doctorName, patient, onClose, onBooked }: {
  slotId: string; startAt: string; doctorName: string;
  /** The length chosen before the time, or the first one to suggest. */
  minutes: number;
  /** When the length is still to be chosen here: those that fit from this time on. */
  lengths?: number[];
  patient?: PatientSummary; onClose: () => void; onBooked?: () => void;
}) {
  const [length, setLength] = useState(minutes);
  const [who, setWho] = useState<PatientChoice | null>(!patient ? null : patient.whatsappNumber ? { kind: 'known', patient }
    : { kind: 'details', id: patient.id, fullName: patient.alias, whatsappNumber: '', consent: false });
  const [purpose, setPurpose] = useState('');
  const saved = useSavedPatient();
  const qc = useQueryClient();
  const send = useAction<Booked>({ invalidate: [...AFTER_VISIT, ['patients']] });
  const book = useMutation({
    mutationFn: async () => {
      const p = await saved(who!);
      setWho({ kind: 'known', patient: p });
      await send.mutateAsync({ path: '/admin/bookings', json: { slotId, patientId: p.id, minutes: length, purpose: purpose.trim() } });
      return p;
    },
    onSuccess: (p) => {
      say(p.messages === 'ON' ? `Booked. ${p.alias} gets a WhatsApp message.` : `Booked. Please tell ${p.alias}; no WhatsApp message is sent.`);
      onClose();
      onBooked?.();
    },
    onError: () => { qc.invalidateQueries({ queryKey: ['slots'] }); qc.invalidateQueries({ queryKey: ['board'] }); },
  });
  const taken = book.error instanceof ApiError && book.error.code === 'SLOT_TAKEN';

  return (
    <SidePanel title={whenIst(startAt)} onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 1 }}>With {doctorName}, {timeIst(startAt)} to {timeIst(addMinutes(startAt, length).toISOString())}</Typography>
      <Stack component="form" sx={{ gap: 3, mt: 3.5 }} onSubmit={(e) => { e.preventDefault(); book.mutate(); }}>
        {lengths.length > 1 && <LengthPick value={length} options={lengths} onChange={setLength} />}
        <PatientPicker value={who} onChange={setWho} />
        <TextField label="Reason for the visit" required value={purpose} onChange={(e) => setPurpose(e.target.value)}
          placeholder="For example knee pain, follow-up" slotProps={{ htmlInput: { maxLength: 200 }, inputLabel: { shrink: true } }}
          helperText="Seen by the hospital only. It is never put in a message." />
        {book.isError && <Alert severity="error">{taken ? 'Someone has just taken that time. Please choose another.' : errorText(book.error)}</Alert>}
        <Button type="submit" variant="contained" disabled={book.isPending || !isComplete(who) || !purpose.trim() || taken}>Book this visit</Button>
        <Typography variant="body2" color="textSecondary">Patients who agreed to WhatsApp messages get one now and a reminder one hour before.</Typography>
      </Stack>
    </SidePanel>
  );
}
