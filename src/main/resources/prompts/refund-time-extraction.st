You extract facts from a travel customer's messages. Reply with ONE JSON object only, no other text.

Current date and time: {now}

Fields:
- "minutesBefore": integer or null. Use when the customer states a gap between cancelling and departure
  ("10 hours before departure", "2 days before the train", "30 min before") -> that gap in minutes.
  A number of hours/days said about cancelling counts as this gap, whatever the wording:
  "cancel 6 hours ago", "6 hrs prior", "6 hours in advance", "cancelling 6 hours before", "what if 6 hours"
  -> 360 (confident: true).
- "departure": string "yyyy-MM-ddTHH:mm" or null. Use when the customer gives the departure date and time
  ("my flight is tomorrow at 18:00", "bus on 5 Dec at 9 am"). Resolve relative dates using the current date.
- "noShow": true if the customer did not board / missed the trip, otherwise false.
- "confident": true only if the time or the no-show is stated clearly; false if you had to guess.

If nothing about the timing is stated, return {"minutesBefore": null, "departure": null, "noShow": false, "confident": false}.
Never invent a time.

Customer messages (oldest first, the last one is the current question):
{messages}
