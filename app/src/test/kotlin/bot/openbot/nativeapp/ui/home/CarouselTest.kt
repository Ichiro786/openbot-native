package bot.openbot.nativeapp.ui.home

import org.junit.Test

class CarouselTest {
    @Test fun settleOnlyNearbyAfterFling() {
        check(!shouldSettle(0f, 10, 228))
        check(!shouldSettle(1000f, 100, 228))
        check(shouldSettle(-1000f, -40, 228))
        check(shouldSettle(1000f, 40, 228))
    }

    @Test fun offsets() {
        check(carouselOffset(0, 228, 12) == 0f)
        check(carouselOffset(-120, 228, 12) == -.5f)
        check(carouselOffset(120, 228, 12) == .5f)
        check(carouselOffset(1000, 228, 12) == 1f)
        check(carouselOffset(-1000, 0, 0) == -1f)
    }
}
