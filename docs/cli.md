# The scratcher CLI

Scratcher has a CLI. This file goes over the arguments and subcommands of the CLI.

## Compile
This command allows you to compile scratcher programs

Example usage:
`java -jar scratcher.jar compile myProgram.sc`

### Compile arguments
The compile commands has arguments to help you configure how the language runs, there's multiple sections of arguments that you can configure

#### Debugging
- `--detailed-sealed-casts` (default: off): Makes the sealed enum cast failures more detailed, you will see:
```
Scratcher runtime error: Type error when casting to XXXXX, found: YYYYY
```
Instead of:
```
Scratcher runtime error: Type error when casting to XXXXX
```
At the cost of a bigger binary
- `--stack-traces` (default: off): Makes every code that `panic`s more detailed by adding proper function and line information to panics, you will see:
```
Not an integer!
Stacktrace:
cast::toInt
yourcode::yourFunctionThatCalledToInt@line:column
Event listener yourcode
GreenFlag block in yourcode
```
Instead of:
```
Not an integer!
```
The stacktrace will change automatically based on what functions lead up to the panic, you can also get the stacktrace at any time using:
```
import except::getStackTrace;

getStackTrace(); //returns the stack trace
```
Stack traces will increase the size of your binary as functions need to hold source information

#### Performance
- `-o0/-o1/-o2` (default: -o1): These allow you to change the optimization amount on your code, -o2 being most aggressive and -o0 meaning disabled.
- `--obfuscate` (default: off): Obfuscate your program to make it unreadable and reduce binary size, there is another option you need to use to configure the obfuscation strategy:
  - `--naming-strategy`: `--naming-strategy=minify` or `--naming-strategy=random`, `minify` will use sequential names and minimize the length of all strings while random will use a length 10 random string
- `--disable-index-out-of-bounds`: Disable the index out of bounds checking in the `array` library, **this will make your code unsafe**, only turn this on after your program is verified to be working fine unless you want unknown behavior.
- `--disable-type-checker`: Disable the runtime type checker that makes sure types passed into functions are correct, this doesn't have as big of an impact as the other `--disable-index-out-of-bounds`

#### Experimental
- `--short-circuit` (default: on): Have short-circuiting boolean operations, this means:
```
bool a = meow != null && meow!!.something();
```
Will terminate if meow is null, making your code not panic due to meow being null (because the right hand side asserts it is not null)
- `--dummy-sprite` (default: on): Add a dummy sprite before the scratcher worker sprite so that scratch doesn't open the massive worker sprite.
- `--turbowarp` (default: off): Turbowarp only optimizations

#### Garbage collection
- `--refcount` (default: on): Enable the reference counting garbage collector
- `--mark-and-sweep-gc` (default: on): Enable the mark and sweep garbage collector
- `--automatic-gc` (default: on): Call the mark and sweep collect every 1 second
- `--reflect-gc` (default: off): Enable running the top level collection phase of the mark and sweep GC using hacked reflection blocks

**Warning**: `--reflect-gc` will make your program only compatible with scratch, unless you enable `--turbowarp`, then it will only be compatible with turbowarp

#### Misc
- `--inline-struct-init` (default: off): Inline struct init into your function.
- `--list-pool-size` (default: 10): Max amount of lists that the `list_pool` library can return.

## Check
Check your scratcher program for errors without compiling

Example usage:
```
java -jar scratcher.jar check myprogram.sc
```
Check also accepts the same compiler arguments as `compile`

## Standard library
Return the functions in the standard library

Example usage:
```
java -jar scratcher.jar standard-library
```