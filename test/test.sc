import cast;
import looks;
import except::panic;
import array::*;

on GreenFlag {
    bool[] meow = arrayOf(5, (int index) -> false);

    meow(meow);
}

void meow(bool[] arr) {
    cast::toStr(arr[125]);
}