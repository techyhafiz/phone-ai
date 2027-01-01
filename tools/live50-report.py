"""Summarize synthetic Android runs. Keep all 50 scheduled cases in the denominator."""
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

STEP = re.compile(r"case=(\d+) step=([a-z_]+) pass=(true|false)")
START = re.compile(r"case=(\d+) start model=gemini-4-live distance_profile=(\d+)")
END = re.compile(r"case=(\d+) summary turns=(\d+) voice=(\d+) transcribe=(\d+) blocked=(\d+) failures=(.*)$")
OCR = re.compile(r"ocr_http model=([^ ]+) code=200 ms=(\d+) complete=true len=([1-9]\d*)")
BARE = re.compile(r"case=(\d+) clip=amit .*?heard=(.*)$")


def read_logs(paths):
    cases = {}
    for path in paths:
        if not path.is_file():
            continue
        current = None
        for line in path.read_text(encoding="utf-8-sig",errors="replace").splitlines():
            if match := START.search(line):
                case=int(match[1])
                current={"id":case,"distance_profile":int(match[2]),"source":path.parent.name+"/"+path.name,
                         "voice_ready":False,"transcribe_ready":False,"steps":{},"issues":[],"successful_ocr_ms":[]}
                cases[case]=current
            elif current is not None:
                current.setdefault("lines", []).append(line)
                current["voice_ready"] |= "socket_ready stt=false model=gemini-4-live " in line
                current["transcribe_ready"] |= "socket_ready stt=true model=gemini-transcribe-live-1 " in line
                if step := STEP.search(line):
                    current["steps"][step[2]]=step[3]=="true"
                if "socket_failure " in line or "denied_additional_socket" in line or "provider_close " in line:
                    current["issues"].append(line.split(": ",1)[-1])
                if ocr := OCR.search(line):
                    current["successful_ocr_ms"].append(int(ocr[2]))
                if bare := BARE.search(line):
                    current["bare_name_transcript"]=bare[2]
                if end := END.search(line):
                    current.update(turns=int(end[2]), voice_attempts=int(end[3]),
                                   transcribe_attempts=int(end[4]), blocked=int(end[5]),
                                   failures=end[6].split(",") if end[6] else [])
                    current=None
    return cases


CHECKS = {
    'voice_add': 'Add a spoken line',
    'change_to_five': 'First time correction',
    'change_to_six': 'Second time correction',
    'repeat_time_correction': 'Last repeated time correction',
    'photo_request': 'Open the camera when requested',
    'photo_text': 'Read the correct venue from the photo',
    'photo_venue_change': 'Apply the venue from the photo',
    'ask_for_name': 'Reply to the name prompt',
    'bare_name': 'Apply a name spoken by itself',
    'two_options': 'Show two name choices',
    'choice_selection': 'Register the chosen name',
    'choice_applied': 'Apply the selected name to the notice',
    'handwriting_pad': 'Open the handwriting pad',
    'handwriting_recognition': 'Read the correct handwritten name',
    'handwriting_accepted': 'Register the confirmed handwriting',
    'handwriting_correction': 'Apply the handwritten name',
    'display_only_name': 'Display only the corrected name',
    'read_corrected_details': 'Respond to the readback request',
    'final_retains_edits': 'Retain the expected voice, time, photo and handwriting edits',
    'original_transcribe_socket': 'Use one Transcribe connection',
    'voice_socket_still_open': 'Keep the Gemini 4 Live socket open to the end',
}
CLOCK_CHECKS = ('change_to_five', 'change_to_six', 'repeat_time_correction')
CASES = range(1, 51)
def pair_ready(case):
    return bool(case.get('voice_ready') and case.get('transcribe_ready'))


def succeeded(case):
    return (pair_ready(case) and case.get('turns') is not None and case.get('blocked') == 0
            and all(case.get('steps', {}).get(name) is True for name in CHECKS))



def score(i, record, cases):
    lines = record.get('lines', [])
    steps = record.get('steps', {})
    labels = {v[1]:v[2] for l in lines if (v:=re.search(r'step=(\w+) pass=\w+ draft=(.*) photo=',l))}
    check=next((l for l in lines if " name_check " in l),"")
    corrected="corrected=true" in check
    method=re.search("method=(\\w+)",check)
    risky="unsafe=true" in check
    alt=any('ink_alternative selected=true' in l for l in lines)
    def name(draft):
        m=re.search(r'(?:समन्वयक|संपर्क)\s*[:：]\s*([^.!।]+)',draft)
        return m[1].strip() if m else None
    def venue(draft):
        m=re.search(r'स्थळ\s*[:：]\s*([^.!।]+)',draft)
        return m[1].strip() if m else None
    name_after=name(check.split(' result=')[-1]) if check else None
    known=cases[i]
    expected=known['ink']
    exact=bool(check and name_after=='अमित')
    got_voice=bool((steps.get('bare_name') or corrected) and exact and not risky)
    got_ink=bool((steps.get('handwriting_recognition') or alt) and steps.get('handwriting_accepted') and steps.get('handwriting_correction'))
    final=labels.get("final_retains_edits","")
    right_final=steps.get('final_retains_edits')==True and name(final)==expected and venue(final)==known['venue']
    adjusted=dict(steps,bare_name=got_voice,handwriting_recognition=got_ink)
    substitutions=int(corrected)+int(alt)
    passed=right_final and succeeded({**record,"steps":adjusted})
    extra = {
        "spoken_name_recovery":method[1] if method else "not reached",
        "name_after_recovery":name_after or "",
        "unexpected_change_before_confirmation":risky,
        "correct_spoken_name":got_voice,
        "ink_alternative":alt,
        "exact_final_fields":right_final,
        "complete_with_at_most_one_clarification":bool(passed and substitutions<=1),
        "complete_with_all_recoveries":bool(passed),
        "final_name":name(final) or "",
        "final_venue":venue(final) or "",
    }

    return {
        **{k: bool(steps.get(k)) for k in CHECKS},
        'connected': pair_ready(record),
        'strict': succeeded(record),
        'clocks': all(steps.get(k) for k in CLOCK_CHECKS),
        **{k: v for k, v in extra.items() if isinstance(v, bool)}
    }


def main():
    with ZipFile(Path(__file__).parent / 'test-fixtures/gemini-live50.zip') as inputs:
        fixtures = dict(enumerate(json.loads(inputs.read('cases.json')), start=1))
    paths = [p for folder in sys.argv[1:] for p in sorted(Path(folder).glob('live-notices-*/device.log'))]
    records = read_logs(paths)
    result = [score(i, records.get(i, {}), fixtures) for i in CASES]
    print('## Secretary notice retest')
    print('Each column counts successes out of 50. A missing or disconnected case cannot pass. '
          'The previous run included six setup retries. This run has no automatic voice retries.')
    print()
    print('| Measure | Previous | This run |')
    print('|---|---:|---:|')
    for field, title, before in [
        ('connected', 'Both services connected', 50),
        ('strict', 'Passed every original check', 0),
        ('complete_with_at_most_one_clarification', 'Passed with at most one clarification', 3),
        ('exact_final_fields', 'All expected final fields retained', 21),
        ('voice_add', 'Spoken addition', 50),
        ('clocks', 'All three time corrections', 46),
        ('photo_venue_change', 'Venue applied from photo', 47),
        ('bare_name', 'Name alone applied immediately', 0),
        ('correct_spoken_name', 'Name correct including one clarification', 19),
        ('unexpected_change_before_confirmation', 'Unexpected draft changes (lower is better)', 0),
        ('two_options', 'Both options displayed', 49),
        ('choice_applied', 'Choice applied', 47),
        ('handwriting_recognition', 'First handwriting reading', 23),
        ('handwriting_correction', 'Handwriting applied', 22),
        ('read_corrected_details', 'Readback response', 41),
        ('original_transcribe_socket', 'Original transcription socket', 45),
        ('voice_socket_still_open', 'Voice socket open at end', 48),
    ]:
        print(f'| {title} | {before} | {sum(r[field] for r in result)} |')
    print()
    for label, selected in [('No completed test record', [i for i in CASES if records.get(i,{}).get('turns') is None]),
                            ('Failed after one clarification', [i for i, r in enumerate(result, 1)
                                                               if not r['complete_with_at_most_one_clarification']])]:
        print(label + ' — ' + (', '.join(map(str, selected)) or 'none'))
        print()


if __name__ == '__main__':
    main()
