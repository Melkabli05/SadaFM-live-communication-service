"""Integration checks for the production Lua scripts using a disposable local Redis.

Run from the repository with python3 scripts/check-engagement-redis.py.
Set REDIS_SERVER and REDIS_CLI to the binary paths if they are not on PATH.
The script starts its own loopback-only Redis and never connects to an existing server.
"""
import json
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import socket
import subprocess
import tempfile
import time

LUA = Path(__file__).resolve().parents[1] / 'src/main/resources/lua'
NOW = 10_000_000


def source(*scripts):
    return '\n'.join((LUA / f'{name}.lua').read_text() for name in scripts)


def checks(redis):
    activity = source('room_directory_engagement', 'engagement_guard', 'engagement_activity_actions')
    poll = source('room_directory_engagement', 'engagement_guard', 'engagement_poll_actions')
    schedule = source('engagement_timer_schedule')
    claim = source('engagement_timer_claim')
    ack = source('engagement_timer_ack')
    snapshot = source('engagement_snapshot')

    def room(name):
        keys = [f'test:{{{name}}}:{n}' for n in range(1, 21)]
        redis('HSET', keys[0], 'host', 'host', 'revision', 1)
        redis('ZADD', keys[1], NOW, 'host', NOW, 'mod', NOW, 'listener')
        redis('SADD', keys[2], 'mod')
        redis('ZADD', keys[3], 0, 'host', 1, 'mod')
        return keys

    def change(script, keys, actor, action, data, now=NOW):
        result = redis('EVAL', script, len(keys), *keys, actor, now, NOW - 1000, action,
                       json.dumps(data))
        return result[0], json.loads(result[1]) if len(result) > 1 else None

    new_room = room('new-room')
    snapshot_keys = [new_room[n] for n in (0, 4, 5, 6, 16, 17, 18)]
    def read_snapshot():
        return json.loads(redis('EVAL', snapshot, len(snapshot_keys), *snapshot_keys, 'host', NOW))

    # A new room has no scores. An empty Lua table is not a portable JSON
    # representation for the optional gamification object on join.
    assert 'gamification' not in read_snapshot()
    status, initial = change(activity, new_room, 'host', 'start',
                             dict(id='first', type='HOT_SEAT', speakerUserId='host', prompt='Hello'))
    assert status == 'OK' and 'gamification' not in initial
    redis('HSET', new_room[16], 'host', json.dumps(dict(userId='host', points=0)))
    stats = read_snapshot()['gamification']
    assert [entry['userId'] for entry in stats['players']] == ['host']
    assert 'leaderboard' not in stats
    redis('HSET', new_room[16], 'host', json.dumps(dict(userId='host', points=5)))
    stats = read_snapshot()['gamification']
    assert stats['players'][0]['points'] == 5
    assert stats['leaderboard'] == [dict(userId='host', rank=1, points=5)]

    for kind in ('HOT_SEAT', 'FINISH_SENTENCE'):
        keys = room(kind)
        result, _ = change(activity, keys, 'host', 'start',
                           dict(id='speaking', type=kind, speakerUserId='host', prompt='A prompt'))
        assert result == 'OK'
        with ThreadPoolExecutor(2) as ex:
            futures = [ex.submit(change, activity, keys, actor, 'next',
                                 dict(id='speaking', speakerUserId='mod', expectedTurn=1))
                       for actor in ('host', 'mod')]
            outcomes = [f.result() for f in futures]
        assert sorted(status for status, _ in outcomes) == ['OK', 'ROUND_CHANGED'], outcomes
        assert json.loads(redis('GET', keys[4]))['turn'] == 2
        assert int(redis('HGET', keys[0], 'revision')) == 3
        assert change(activity, keys, 'mod', 'next', dict(id='speaking', speakerUserId='host'))[0] == 'OK'
        if kind == 'FINISH_SENTENCE':
            line = dict(id='speaking', lineId='line', text='The story goes on.', author='Host')
            assert change(activity, keys, 'host', 'story-line', dict(line, expectedTurn=2))[0] == 'ROUND_CHANGED'
            assert redis('LLEN', keys[18]) == 0
            assert change(activity, keys, 'host', 'story-line', dict(line, expectedTurn=3))[0] == 'OK'
            assert redis('LLEN', keys[18]) == 1

    for n, (explanation, review_ms) in enumerate(((None, 5000), ('   ', 5000), ('A useful explanation.', 10000))):
        keys = room(f'quiz-{n}')
        started, event = change(activity, keys, 'host', 'start', dict(
            id='quiz', type='QUIZ_ROUND', prompt='Pick one', options=['One', 'Two'],
            answerIndex=1, explanation=explanation, durationSeconds=15))
        assert started == 'OK'
        card = event['activity']
        assert card.get('answerIndex') is None and card.get('explanation') is None
        deadline = card['endsAt']
        timer = dict(id='quiz', deadline=deadline, phase='QUIZ_REVEAL', system=True)
        assert change(activity, keys, 'host', 'timer', timer, deadline - 1)[0] == 'NOT_DUE'
        status, next_event = change(activity, keys, 'host', 'timer', timer, deadline)
        assert status == 'OK'
        reveal = next_event['activity']
        assert reveal['answerIndex'] == 1 and reveal['quizReviewEndsAt'] == deadline + review_ms
        if n == 2:
            assert reveal['explanation'] == explanation
        timer.update(deadline=deadline + review_ms, phase='QUIZ_REVIEW')
        assert change(activity, keys, 'host', 'timer', timer, deadline + review_ms - 1)[0] == 'NOT_DUE'
        assert change(activity, keys, 'host', 'timer', timer, deadline + review_ms)[0] == 'OK'

    keys = room('word-stale')
    assert change(activity, keys, 'host', 'start', dict(id='current-word', type='WORD_CHALLENGE',
                  prompt='A place to read', answerText='library', answerNormalized='library',
                  wordHintMasks=['_______', 'l______']))[0] == 'OK'
    guess = dict(id='old-word', guessId='guess', guessText='library',
                 normalizedGuess='library', author='Listener')
    assert change(activity, keys, 'listener', 'word-guess', guess)[0] == 'ROUND_CHANGED'
    assert not json.loads(redis('GET', keys[4])).get('wordGuesses')

    keys = room('coexisting')
    deadline = NOW + 15000
    assert change(activity, keys, 'host', 'start', dict(id='quiz', type='QUIZ_ROUND',
                  prompt='A question', options=['A', 'B'], answerIndex=0, durationSeconds=15))[0] == 'OK'
    assert change(poll, keys, 'host', 'open', dict(id='poll', question='Pick one',
                  optionA='A', optionB='B', anonymous=True, hideResultsUntilClose=True,
                  endsAt=deadline))[0] == 'OK'
    _, vote = change(poll, keys, 'listener', 'vote', dict(id='poll', choice='B'))
    assert vote['poll']['resultsHidden'] is True
    assert vote['poll']['countB'] == 0 and 'votersB' not in vote['poll']
    redis('ZREM', keys[1], 'host')

    q = [f'test:{{timers}}:quiz:{n}' for n in range(3)]
    p = [f'test:{{timers}}:poll:{n}' for n in range(3)]
    work = 'room|poll'
    redis('EVAL', schedule, 3, *q, 'room', f'quiz|QUIZ_REVEAL|{deadline}|host', deadline)
    redis('EVAL', schedule, 3, *p, work, f'poll|POLL_CLOSE|{deadline}|host', deadline)
    quiz_claim = redis('EVAL', claim, 6, *q, *p, deadline, 'a')
    poll_claim = redis('EVAL', claim, 6, *q, *p, deadline, 'b')
    assert quiz_claim[:2] == ['CLAIMED', 'room'] and len(quiz_claim) == 4
    assert poll_claim[:2] == ['CLAIMED', work] and poll_claim[4] == 'POLL'
    redis('EVAL', ack, 3, *p, work, poll_claim[2], 'b', '0')
    assert redis('EVAL', claim, 6, *q, *p, deadline, 'c')[1] == work

    timer = dict(id='poll', deadline=deadline, system=True)
    assert change(poll, keys, 'host', 'timer', dict(timer, id='old'), deadline)[0] == 'ROUND_CHANGED'
    assert change(poll, keys, 'host', 'timer', dict(timer, deadline=deadline - 1), deadline)[0] == 'ROUND_CHANGED'
    assert change(poll, keys, 'host', 'timer', timer, deadline - 1)[0] == 'NOT_DUE'
    status, closed = change(poll, keys, 'host', 'timer', timer, deadline)
    assert status == 'OK' and closed['poll']['status'] == 'CLOSED'
    assert closed['poll']['countB'] == 1 and 'votersB' not in closed['poll']
    assert json.loads(redis('GET', keys[4])).get('revealed') is None
    status, revealed = change(activity, keys, 'host', 'timer',
                              dict(timer, id='quiz', phase='QUIZ_REVEAL'), deadline)
    assert status == 'OK' and revealed['activity']['answerIndex'] == 0
    assert change(poll, keys, 'host', 'timer', timer, deadline)[1]['poll']['countB'] == 1

    keys = room('untimed')
    assert change(poll, keys, 'host', 'open',
                  dict(id='poll', question='Untimed?', optionA='A', optionB='B'))[0] == 'OK'
    assert change(poll, keys, 'host', 'timer', timer, deadline)[0] == 'ROUND_CHANGED'
    assert json.loads(redis('HGET', keys[6], 'meta'))['status'] == 'OPEN'


if __name__ == '__main__':
    with tempfile.TemporaryDirectory(prefix='sadafm-redis-') as tmp:
        with socket.socket() as reservation:
            reservation.bind(('127.0.0.1', 0))
            port = reservation.getsockname()[1]
        args = [os.getenv('REDIS_SERVER', 'redis-server'), '--bind', '127.0.0.1',
                '--port', str(port), '--save', '', '--appendonly', 'no', '--dir', tmp]
        server = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for _ in range(100):
                if server.poll() is not None:
                    raise RuntimeError('Test Redis could not start')
                try:
                    with socket.create_connection(('127.0.0.1', port), timeout=0.1):
                        break
                except OSError:
                    time.sleep(0.02)
            else:
                raise RuntimeError('Test Redis did not become ready')

            def redis(*tokens):
                out = subprocess.check_output(
                    [os.getenv('REDIS_CLI', 'redis-cli'), '-h', '127.0.0.1', '-p', str(port),
                     '--json', *map(str, tokens)],
                    text=True,
                )
                return json.loads(out)

            assert redis('PING') == 'PONG'
            checks(redis)
            print('PASS: empty room join snapshot, scoring data, observed-turn race, Quiz review duration, poll/quiz coexistence, and hidden results')
        finally:
            server.terminate()
            server.wait(timeout=5)
