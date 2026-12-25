"""Unit tests for join_check.evaluate(), the comparison the dedicated-server join check relies on.

Run: python3 -m unittest discover -s tools/client-smoke -p 'test_join_check.py'
"""
import unittest

from join_check import REFUSAL_LOG_MARKER, REFUSAL_MESSAGE, JoinCheckError, config_value, evaluate, evaluate_refusal, evaluate_registry_refusal, missing_keys, REGISTRY_REFUSAL_MESSAGE

SLOPED = '0.00000,0.00000,0.00000,1.00000,0.58333,1.00000'
FLAT = '0.00000,0.00000,0.00000,1.00000,0.25000,1.00000'
BLOCK = '"Block{dynamicterrain:layered_dirt}[anchor=floor,layers=4]"'


def server(login, on, collision, top, configured=None):
    return {'login': login, 'block': BLOCK, 'enabled': on, 'configured': on if configured is None else configured,
            'collision': collision, 'collisionTop': top}


def client(join, configured, enabled, collision, collision_top, render_top, quads=6):
    return {'join': join, 'block': BLOCK, 'configured': configured, 'enabled': enabled, 'collision': collision,
            'collisionTop': collision_top, 'renderTop': render_top, 'quads': quads}


class EvaluateTest(unittest.TestCase):
    def test_sloped_server_and_agreeing_client_on_join_and_reconnect_pass(self):
        summary = evaluate([server(1, True, SLOPED, 0.58333), server(2, True, SLOPED, 0.58333)],
                           [client(1, True, True, SLOPED, 0.58333, 1.0), client(2, True, True, SLOPED, 0.58333, 1.0)],
                           True, True)
        self.assertTrue(summary['passed'])
        self.assertEqual(summary['joins'], 2)

    def test_flat_everywhere_passes_when_flat_is_expected(self):
        evaluate([server(1, False, FLAT, 0.25), server(2, False, FLAT, 0.25)],
                 [client(1, False, False, FLAT, 0.25, 0.25), client(2, False, False, FLAT, 0.25, 0.25)],
                 False, False)

    def test_client_rendering_flat_against_a_sloped_server_fails(self):
        # The exact mismatch the COMMON->SERVER fix prevented: server collides against slopes,
        # client still has the key off and renders/predicts flat.
        with self.assertRaisesRegex(JoinCheckError, 'rendered top'):
            evaluate([server(1, True, SLOPED, 0.58333), server(2, True, SLOPED, 0.58333)],
                     [client(1, False, False, FLAT, 0.25, 0.25), client(2, True, True, SLOPED, 0.58333, 1.0)],
                     True, True)

    def test_reconnect_that_loses_the_synced_value_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'client join 2'):
            evaluate([server(1, True, SLOPED, 0.58333), server(2, True, SLOPED, 0.58333)],
                     [client(1, True, True, SLOPED, 0.58333, 1.0), client(2, False, False, FLAT, 0.25, 0.25)],
                     True, True)

    def test_collision_shape_must_match_the_server_exactly(self):
        other = '0.00000,0.00000,0.00000,1.00000,0.50000,1.00000'
        with self.assertRaisesRegex(JoinCheckError, 'differs from the server'):
            evaluate([server(1, True, SLOPED, 0.58333), server(2, True, SLOPED, 0.58333)],
                     [client(1, True, True, other, 0.5, 1.0), client(2, True, True, SLOPED, 0.58333, 1.0)],
                     True, True)

    def test_a_missing_reconnect_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'expected 2'):
            evaluate([server(1, True, SLOPED, 0.58333)], [client(1, True, True, SLOPED, 0.58333, 1.0)], True, True)

    def test_a_rewritten_config_file_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'server config file'):
            evaluate([server(1, False, FLAT, 0.25), server(2, False, FLAT, 0.25)],
                     [client(1, False, False, FLAT, 0.25, 0.25), client(2, False, False, FLAT, 0.25, 0.25)],
                     False, True)

    def test_an_empty_model_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'no quads'):
            evaluate([server(1, False, FLAT, 0.25), server(2, False, FLAT, 0.25)],
                     [client(1, False, False, FLAT, 0.25, -1.0, quads=0),
                      client(2, False, False, FLAT, 0.25, 0.25)],
                     False, False)


class AddonActivationTest(unittest.TestCase):
    """The add-on turns slopes on while the file (and the synced key) keep saying false."""

    def test_sloped_with_the_key_still_false_passes_when_expected(self):
        summary = evaluate([server(1, True, SLOPED, 0.58333, False), server(2, True, SLOPED, 0.58333, False)],
                           [client(1, False, True, SLOPED, 0.58333, 1.0), client(2, False, True, SLOPED, 0.58333, 1.0)],
                           True, False, expect_config=False)
        self.assertFalse(summary['config'])

    def test_an_add_on_that_rewrites_the_file_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'server config file'):
            evaluate([server(1, True, SLOPED, 0.58333, False), server(2, True, SLOPED, 0.58333, False)],
                     [client(1, False, True, SLOPED, 0.58333, 1.0), client(2, False, True, SLOPED, 0.58333, 1.0)],
                     True, True, expect_config=False)

    def test_a_client_that_missed_the_activation_fails(self):
        with self.assertRaisesRegex(JoinCheckError, 'client join 1: effective state'):
            evaluate([server(1, True, SLOPED, 0.58333, False), server(2, True, SLOPED, 0.58333, False)],
                     [client(1, False, False, FLAT, 0.25, 0.25), client(2, False, True, SLOPED, 0.58333, 1.0)],
                     True, False, expect_config=False)


class RefusalTest(unittest.TestCase):
    LOG = '[Server thread/WARN] [SlopesActivationEvents]: ' + REFUSAL_LOG_MARKER + ' Player123: ...\n'

    def test_refused_at_first_login_with_the_update_message_passes(self):
        report = {'refused': True, 'join': 1, 'samples': [], 'texts': ['Disconnected', REFUSAL_MESSAGE, 'Back']}
        self.assertTrue(evaluate_refusal(report, self.LOG, False, False)['refused'])

    def test_a_client_that_was_let_in_fails(self):
        report = {'refused': False, 'samples': [{'join': 1}], 'texts': []}
        with self.assertRaisesRegex(JoinCheckError, 'not disconnected'):
            evaluate_refusal(report, '', False, False)

    def test_a_refusal_without_the_message_fails(self):
        report = {'refused': True, 'join': 1, 'samples': [], 'texts': ['Connection lost', 'Timed out']}
        with self.assertRaisesRegex(JoinCheckError, 'update message'):
            evaluate_refusal(report, self.LOG, False, False)

    def test_a_refusal_after_reaching_the_world_fails(self):
        report = {'refused': True, 'join': 2, 'samples': [{'join': 1}], 'texts': [REFUSAL_MESSAGE]}
        with self.assertRaisesRegex(JoinCheckError, 'reached the world'):
            evaluate_refusal(report, self.LOG, False, False)


class RegistryRefusalTest(unittest.TestCase):
    MATERIALS={'dynamicterrain:layered_sculk','dynamicterrain:layered_glowstone'}
    KEYS=', '.join(f'ResourceKey[minecraft:{kind} / {material}]' for kind in ('block','item') for material in ('dynamicterrain:layered_glowstone','dynamicterrain:layered_sculk'))
    LOG='[Server thread/INFO]: Dev lost connection: Disconnected'
    REPORT={'refused':True,'join':1,'samples':[],'texts':['Connection Lost',REGISTRY_REFUSAL_MESSAGE+' '+KEYS,'Back to Server List']}

    def test_exact_registry_keys_and_clean_early_refusal_pass(self):
        self.assertTrue(evaluate_registry_refusal(self.REPORT,[],self.LOG,True,True,self.MATERIALS)['registry_refused'])

    def test_missing_or_unexpected_keys_fail(self):
        for keys in (self.KEYS.split(', ')[0], self.KEYS+', ResourceKey[minecraft:block / other:unknown]'):
            with self.assertRaisesRegex(JoinCheckError,'keys differ'):
                evaluate_registry_refusal(dict(self.REPORT,texts=[REGISTRY_REFUSAL_MESSAGE+' '+keys]),[],self.LOG,True,True,self.MATERIALS)

    def test_a_block_without_an_item_misses_only_its_block_key(self):
        side='ResourceKey[minecraft:block / dynamicterrain:layered_glowstone_side]'
        materials=self.MATERIALS|{'block:dynamicterrain:layered_glowstone_side'}
        def refusal(keys):
            return evaluate_registry_refusal(dict(self.REPORT,texts=[REGISTRY_REFUSAL_MESSAGE+' '+keys]),[],self.LOG,True,True,materials)
        self.assertTrue(refusal(self.KEYS+', '+side)['registry_refused'])
        for keys in (self.KEYS, self.KEYS+', '+side+', '+side.replace('minecraft:block','minecraft:item')):
            with self.assertRaisesRegex(JoinCheckError,'keys differ'):
                refusal(keys)

    def test_only_exact_layered_ids_are_expected(self):
        for wrong in ('layered_dirt','other:layered_dirt','item:dynamicterrain:layered_dirt','block:','dynamicterrain:layered_dirt '):
            with self.assertRaisesRegex(JoinCheckError,'exact dynamicterrain'):
                missing_keys({wrong})

    def test_generic_disconnect_is_not_a_registry_refusal(self):
        with self.assertRaisesRegex(JoinCheckError,'not the NeoForge'):
            evaluate_registry_refusal(dict(self.REPORT,texts=['Timed out']),[],self.LOG,True,True,self.MATERIALS)

    def test_successful_login_or_reconnect_refusal_fails(self):
        for report,records in ((dict(self.REPORT,samples=[{'join':1}]),[]),(self.REPORT,[{'login':1}])):
            with self.assertRaisesRegex(JoinCheckError,'successful login'):
                evaluate_registry_refusal(report,records,self.LOG,True,True,self.MATERIALS)
        with self.assertRaisesRegex(JoinCheckError,'first-login'):
            evaluate_registry_refusal(dict(self.REPORT,join=2),[],self.LOG,True,True,self.MATERIALS)

    def test_changed_config_and_missing_server_disconnect_fail(self):
        with self.assertRaisesRegex(JoinCheckError,'config changed'):
            evaluate_registry_refusal(self.REPORT,[],self.LOG,False,True,self.MATERIALS)
        with self.assertRaisesRegex(JoinCheckError,'clean early disconnect'):
            evaluate_registry_refusal(self.REPORT,[],'',True,True,self.MATERIALS)


class ConfigValueTest(unittest.TestCase):
    def test_reads_the_key_from_a_neoforge_toml(self):
        text = '#When true, every existing layered block...\nenableSlantedSlopes = true\n#Range: 1 ~ 16\ncollisionGridSize = 3\n'
        self.assertIs(config_value(text), True)
        self.assertIs(config_value('enableSlantedSlopes = false\n'), False)
        self.assertIsNone(config_value('collisionGridSize = 3\n'))


if __name__ == '__main__':
    unittest.main()
