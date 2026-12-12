package playground

import kotlinx.coroutines.runBlocking
import spellbook.jsonEquals
import spellbook.reactive.Computed
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** The app's screens, checked against the oracle through random changes, on real dispatchers. */
class PlaygroundTest {

    @Test
    fun `screens are right from a cold start`() = runBlocking {
        val lab = Lab(App.data(items = 1_000))
        lab.load()
        lab.watch()
        assertTrue(lab.converged(), lab.differences())
        lab.close()
    }

    @Test
    fun `screens stay right through random changes, checked after each`() = runBlocking {
        val lab = Lab(App.data(items = 500, history = 50))
        lab.load()
        lab.watch()
        assertTrue(lab.converged(), lab.differences())
        val random = Random(42)
        repeat(300) { step ->
            mutate(lab, random, 500)
            assertTrue(lab.converged(), "After change $step:\n${lab.differences()}")
        }
        lab.close()
    }

    @Test
    fun `screens end up right after changes made faster than they can be computed`() = runBlocking {
        val lab = Lab(App.data(items = 1_000))
        lab.load()
        lab.watch()
        val random = Random(7)
        repeat(5) {
            repeat(500) { mutate(lab, random, 1_000) }
            assertTrue(lab.converged(), lab.differences())
        }
        lab.close()
    }

    @Test
    fun `nothing is listened to after the screens stop`() = runBlocking {
        val lab = Lab(App.data(items = 300))
        lab.load()
        lab.watch()
        assertTrue(lab.converged(), lab.differences())
        lab.close()
        lab.quiet(500)
        assertTrue(lab.subscriptions.get() == 0, "Still subscribed to ${lab.subscriptions.get()} routes")
    }

    @Test
    fun `no screen ever shows a mix of values from before and after a change`() = runBlocking {
        val lab = Lab(App.data(items = 500, history = 50))
        lab.load()
        lab.watch()
        assertTrue(lab.converged(), lab.differences())
        val random = Random(42)
        repeat(100) { step ->
            val before = App.watched.associateWith { lab.emitted.getValue(it).size }
            mutate(lab, random, 500)
            assertTrue(lab.converged(), "After change $step:\n${lab.differences()}")
            lab.quiet(20)
            val expected = lab.expected()
            for (path in App.watched) for (emission in lab.emitted.getValue(path).drop(before.getValue(path))) {
                assertTrue(emission is Computed.Value && jsonEquals(emission.value, expected[path]), "After change $step, $path showed $emission")
            }
        }
        lab.close()
    }
}
