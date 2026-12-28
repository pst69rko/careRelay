import { useState } from 'react';
import { Alert, Box, Button, IconButton, Stack, TextField, Typography } from '@mui/material';
import type { Bill, Visit } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Pick, Row, Rows, SidePanel, Status, display, errorText } from '../../components/ui';
import { shortWhen } from '../../time/ist';
import { PAY_METHODS, billWord, labelOf, rupees } from '../../words';

/** A visit's bill: make it, take payments, or cancel it with a reason. Records only; no money moves here. */
export function BillPanel({ visit, bill, onClose }: { visit: Visit; bill?: Bill; onClose: () => void }) {
  return (
    <SidePanel title={bill ? `Bill ${bill.number}` : 'New bill'} onClose={onClose} width={560}>
      <Typography color="textSecondary" sx={{ mt: 1 }}>{visit.patientAlias}, {shortWhen(visit.startAt)} with {visit.doctorName}</Typography>
      {bill ? <Existing key={bill.id} bill={bill} onClose={onClose} /> : <NewBill visit={visit} onClose={onClose} />}
    </SidePanel>
  );
}

type Line = { description: string; quantity: string; unitPrice: string };
const price = (l: Line) => Math.round(Number(l.quantity || 0) * Number(l.unitPrice || 0) * 100) / 100;

function NewBill({ visit, onClose }: { visit: Visit; onClose: () => void }) {
  const [lines, setLines] = useState<Line[]>([{ description: 'Consultation', quantity: '1', unitPrice: '' }]);
  const save = useAction({ invalidate: [['bills']], onSuccess: () => { say('Bill saved.'); onClose(); } });
  const total = lines.reduce((s, l) => s + price(l), 0);
  const set = (i: number, change: Partial<Line>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...change } : l)));
  return (
    <Stack component="form" sx={{ mt: 4, gap: 3 }} onSubmit={(e) => { e.preventDefault(); save.mutate({ path: '/admin/bills', json: { visitId: visit.id,
      items: lines.map((l) => ({ description: l.description, quantity: Number(l.quantity), unitPrice: Number(l.unitPrice) })) } }); }}>
      {lines.map((l, i) => (
        <Box key={i} role="group" aria-label={`Item ${i + 1}`} sx={{ display: 'grid', gridTemplateColumns: '1fr 56px 104px 44px', columnGap: 2, alignItems: 'end' }}>
          <TextField label="For" required value={l.description} onChange={(e) => set(i, { description: e.target.value })} slotProps={{ htmlInput: { maxLength: 120 } }} />
          <TextField label="How many" required type="number" value={l.quantity} onChange={(e) => set(i, { quantity: e.target.value })}
            slotProps={{ htmlInput: { min: 1, max: 999 }, inputLabel: { sx: { whiteSpace: 'nowrap', overflow: 'visible' } } }} />
          <TextField label="Price, ₹" required type="number" value={l.unitPrice} onChange={(e) => set(i, { unitPrice: e.target.value })} slotProps={{ htmlInput: { min: 0, step: '0.01' } }} />
          {lines.length > 1 && (
            <IconButton aria-label={`Remove item ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>
              <svg width="14" height="14" viewBox="0 0 14 14" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M1 1l12 12M13 1L1 13" /></svg>
            </IconButton>
          )}
        </Box>
      ))}
      <Button variant="text" sx={{ alignSelf: 'flex-start' }} onClick={() => setLines([...lines, { description: '', quantity: '1', unitPrice: '' }])}>Add another item</Button>
      <Total label="Total" amount={total} />
      {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
      <Button type="submit" variant="contained" disabled={save.isPending || total <= 0}>Save bill</Button>
    </Stack>
  );
}

function Total({ label, amount }: { label: string; amount: number }) {
  return (
    <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'baseline' }}>
      <Typography>{label}</Typography><Box component="span" sx={{ ...display, fontSize: 34 }}>{rupees(amount)}</Box>
    </Stack>
  );
}

function Existing({ bill: b, onClose }: { bill: Bill; onClose: () => void }) {
  const [amount, setAmount] = useState(String(b.due));
  const [method, setMethod] = useState('UPI');
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('');
  const pay = useAction<Bill>({ invalidate: [['bills']], onSuccess: (x) => { say(x.due > 0 ? `Payment saved. ${rupees(x.due)} left to pay.` : 'Paid in full.'); onClose(); } });
  const cancel = useAction({ invalidate: [['bills']], onSuccess: () => { say('Bill cancelled.'); onClose(); } });
  return (
    <Box sx={{ mt: 4 }}>
      <Status word={billWord(b.status)} />
      <Box sx={{ mt: 2 }}>
        <Rows label="Items">
          {b.items.map((i, n) => (
            <Row key={n} sx={{ py: 1.5, justifyContent: 'space-between' }}>
              <span>{i.description}{i.quantity > 1 && ` × ${i.quantity}`}</span><span>{rupees(i.quantity * i.unitPrice)}</span>
            </Row>
          ))}
        </Rows>
      </Box>
      <Box sx={{ mt: 2.5 }}><Total label="Total" amount={b.total} /></Box>
      {b.payments.map((x, n) => (
        <Stack key={n} direction="row" sx={{ justifyContent: 'space-between', mt: 1, color: 'text.secondary' }}>
          <span>{labelOf(PAY_METHODS, x.method)}, {shortWhen(x.at)}</span><span>{rupees(x.amount)}</span>
        </Stack>
      ))}

      {cancelling ? (
        <Stack component="form" sx={{ gap: 3, mt: 5 }} onSubmit={(e) => { e.preventDefault(); cancel.mutate({ path: `/admin/bills/${b.id}/cancel`, json: { reason } }); }}>
          <Typography variant="h3">Cancel this bill?</Typography>
          {b.paid > 0 && <Typography color="textSecondary">{rupees(b.paid)} was already paid. Return it to the patient yourself; the record of the payment stays.</Typography>}
          <TextField label="Why" required autoFocus value={reason} onChange={(e) => setReason(e.target.value)} />
          {cancel.isError && <Alert severity="error">{errorText(cancel.error)}</Alert>}
          <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
            <Button type="submit" variant="contained" color="error" disabled={cancel.isPending}>Cancel the bill</Button>
            <Button variant="outlined" onClick={() => setCancelling(false)}>Keep it</Button>
          </Stack>
        </Stack>
      ) : <>
        {b.due > 0 && (
          <Stack component="form" sx={{ gap: 3, mt: 5 }} onSubmit={(e) => { e.preventDefault(); pay.mutate({ path: `/admin/bills/${b.id}/payments`, json: { amount: Number(amount), method } }); }}>
            <Typography variant="h3">{rupees(b.due)} to pay</Typography>
            <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 3 }}>
              <TextField label="Amount received, ₹" required type="number" value={amount} onChange={(e) => setAmount(e.target.value)} slotProps={{ htmlInput: { min: 0.01, max: b.due, step: '0.01' } }} />
              <Pick label="Paid by" value={method} onChange={setMethod} options={PAY_METHODS} />
            </Box>
            {pay.isError && <Alert severity="error">{errorText(pay.error)}</Alert>}
            <Button type="submit" variant="contained" disabled={pay.isPending}>Record payment</Button>
          </Stack>
        )}
        <Button variant="text" color="error" sx={{ mt: 3 }} onClick={() => setCancelling(true)}>Cancel this bill</Button>
      </>}
    </Box>
  );
}
